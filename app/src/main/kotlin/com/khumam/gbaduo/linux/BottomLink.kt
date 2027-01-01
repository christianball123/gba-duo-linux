package com.khumam.gbaduo.linux

import android.util.Log
import androidx.compose.ui.input.pointer.PointerEventType
import java.io.File
import java.io.RandomAccessFile
import java.lang.invoke.VarHandle
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * The AYN Thor's bottom screen. As in Peanuts Native for Linux (whose `pnl_bottom.h` link this speaks, see bottom/), a small separate
 * program, gbaduo-bottom, holds the window there: in ArmadaOS Game Mode the bottom screen is its own Xwayland display,
 * reached only through `armada-run-bottom`. This side writes the page's pixels into a shared file and reads the fingers back.
 */
class BottomLink(private val onTouch: (PointerEventType, Float, Float) -> Unit) {
    private val path: File
    private val map: MappedByteBuffer
    private var process: Process? = null
    private var viaArmada = false
    private var tries = 0
    private var nextSpawn = 0L
    private var readySeen = 0
    private var seq = 0L
    private var touchTail = 0
    private var fingerDown = false
    /** Never coming: no second screen here, or the window kept closing. */
    var gaveUp = false
        private set
    /** The window is up and showing pages. */
    var ready = false
        private set
    var panelW = 0
        private set
    var panelH = 0
        private set
    /** A crash or quit without [close]: still remove the file and the window. (Declared before init, which registers it.) */
    private val exitHook = Thread { path.delete(); process?.destroy(); adopted?.destroy() }

    init {
        val dir = listOf("/dev/shm", System.getenv("XDG_RUNTIME_DIR"), "/tmp").firstOrNull { it != null && File(it).canWrite() }!!
        path = File(dir, "gbaduo-bottom-${ProcessHandle.current().pid()}")
        RandomAccessFile(path, "rw").use { f ->
            f.setLength(MAP_BYTES)
            map = f.channel.map(FileChannel.MapMode.READ_WRITE, 0, MAP_BYTES)
        }
        map.order(ByteOrder.nativeOrder())
        map.putInt(OFF_MAGIC, MAGIC)
        map.putInt(OFF_VERSION, VERSION)
        map.putInt(OFF_HOST_PID, ProcessHandle.current().pid().toInt())
        VarHandle.fullFence()
        Runtime.getRuntime().addShutdownHook(exitHook)
    }


    private fun spawn() {
        val exe = helperExe()
        if (exe == null) { Log.w(TAG, "gbaduo-bottom is missing: no bottom screen"); gaveUp = true; return }
        val armada = File(ARMADA_RUN_BOTTOM)
        viaArmada = System.getenv("GBADUO_BOTTOM_DIRECT") != "1" && armada.canExecute()
        val cmd = if (viaArmada) listOf(armada.path, "--", exe.path, path.path) else listOf(exe.path, path.path)
        val log = File(System.getenv("GBADUO_BOTTOM_LOG") ?: "/tmp/gbaduo-bottom-${uid()}.log")
        tries++
        map.putInt(OFF_HELPER_PID, 0)
        val pb = ProcessBuilder(cmd).redirectErrorStream(true)
            .redirectOutput(if (tries > 1) ProcessBuilder.Redirect.appendTo(log) else ProcessBuilder.Redirect.to(log))
        pb.environment().remove("LD_PRELOAD")
        if (viaArmada) pb.environment()["PNL_BOTTOM_ARMADA"] = "1"
        pb.environment()["PNL_BOTTOM_TITLE"] = "GBADuo Companion"
        // The helper's own options (PNL_BOTTOM_CRT, PNL_BOTTOM_DISPLAY...) can also be given as GBADUO_BOTTOM_*.
        for ((k, v) in System.getenv()) if (k.startsWith("GBADUO_BOTTOM_")) pb.environment()["PNL_BOTTOM_" + k.removePrefix("GBADUO_BOTTOM_")] = v
        process = runCatching { pb.start() }.onFailure { Log.w(TAG, "could not start $cmd: $it") }.getOrNull()
        if (process == null) gaveUp = true
        else Log.i(TAG, "bottom screen window started (${if (viaArmada) "Game Mode, through armada-run-bottom" else "direct"}), log: $log")
    }

    private fun uid(): String = runCatching { File("/proc/self/status").readLines().first { it.startsWith("Uid:") }.split(Regex("\\s+"))[1] }.getOrDefault("0")

    /** Call often on the main thread: keeps the window up and passes fingers on. */
    fun service() {
        if (gaveUp) return
        val now = System.currentTimeMillis()
        val p = process
        if (p == null) {
            if (now >= nextSpawn) {
                if (tries >= 4) { Log.w(TAG, "the bottom screen window keeps closing; giving up for this game"); gaveUp = true; lastStatus = "kept closing"; return }
                spawn()
            }
        } else if (!p.isAlive) {
            val code = p.exitValue()
            process = null
            if (code == EXIT_NO_SCREEN) { Log.i(TAG, "no second screen here"); gaveUp = true; ready = false; lastStatus = "no second screen found"; return }
            val helperPid = map.getInt(OFF_HELPER_PID)
            if (code == 0 && viaArmada && helperPid != 0 && ProcessHandle.of(helperPid.toLong()).map { it.isAlive }.orElse(false)) {
                // armada-run-bottom handed the window off and returned: follow the window itself.
                process = null
                adopted = ProcessHandle.of(helperPid.toLong()).orElse(null)
            } else if (!(code == 0 && viaArmada && now < adoptUntil(now))) {
                Log.w(TAG, "bottom screen window closed ($code)")
                ready = false
                nextSpawn = now + 1000L * tries
            }
        }
        adopted?.let { if (!it.isAlive) { adopted = null; ready = false; nextSpawn = now + 1000L * tries; Log.w(TAG, "bottom screen window closed") } }
        if (process == null && adopted == null && map.getInt(OFF_HELPER_PID) != 0) {
            val hp = map.getInt(OFF_HELPER_PID).toLong()
            if (ProcessHandle.of(hp).map { it.isAlive }.orElse(false)) adopted = ProcessHandle.of(hp).orElse(null)
        }
        val r = map.getInt(OFF_HELPER_READY)
        if (r != readySeen) {
            readySeen = r
            ready = true
            tries = 1
            Log.i(TAG, "showing on ${where()} (${map.getInt(OFF_PANEL_W)}x${map.getInt(OFF_PANEL_H)})")
            lastStatus = "showing on ${where()}"
        }
        panelW = map.getInt(OFF_PANEL_W)
        panelH = map.getInt(OFF_PANEL_H)
        readTouches()
    }

    private var adopted: ProcessHandle? = null
    private var adoptStart = 0L
    private fun adoptUntil(now: Long): Long { if (adoptStart == 0L) adoptStart = now; return adoptStart + 8000 }

    private fun where(): String {
        val b = ByteArray(64)
        for (i in 0 until 64) b[i] = map.get(OFF_WHERE + i)
        return String(b, 0, b.indexOf(0).let { if (it < 0) 64 else it })
    }

    private fun readTouches() {
        val head = map.getInt(OFF_TOUCH_HEAD)
        if (head - touchTail > TOUCH_RING) touchTail = head - TOUCH_RING
        while (touchTail != head) {
            val o = OFF_TOUCH + (touchTail % TOUCH_RING) * 16
            val x = map.getFloat(o + 4)
            val y = map.getFloat(o + 8)
            val down = map.getInt(o + 12) != 0
            touchTail++
            val type = when {
                down && !fingerDown -> PointerEventType.Press
                down -> PointerEventType.Move
                fingerDown -> PointerEventType.Release
                else -> continue
            }
            fingerDown = down
            onTouch(type, x, y)
        }
    }

    /** A buffer for the next frame, [w] x [h] RGBA; hand it to [present] when filled. */
    fun nextBuffer(w: Int, h: Int): ByteBuffer {
        val off = PIXELS_OFF + ((seq + 1) and 1L) * BUF_BYTES
        return map.slice(off.toInt(), w * h * 4).order(ByteOrder.nativeOrder())
    }

    fun present(w: Int, h: Int) {
        map.putInt(OFF_FRAME_W, w)
        map.putInt(OFF_FRAME_H, h)
        seq++
        VarHandle.releaseFence()
        map.putLong(OFF_FRAME_SEQ, seq)
        VarHandle.fullFence()
    }

    fun close() {
        map.putInt(OFF_QUIT, 1)
        VarHandle.fullFence()
        // The helper keeps its mapping after the name is gone: unlink now, so nothing is left in /dev/shm.
        path.delete()
        runCatching { Runtime.getRuntime().removeShutdownHook(exitHook) }
        val p = process
        val a = adopted
        val stop = Thread {
            // The helper sees the quit flag and closes its window; give it a moment, then make sure.
            val until = System.currentTimeMillis() + 1500
            while (System.currentTimeMillis() < until && (p?.isAlive == true || a?.isAlive == true)) Thread.sleep(50)
            p?.takeIf { it.isAlive }?.destroy()
            a?.takeIf { it.isAlive }?.destroy()
        }
        stop.start()
        // Leaving the app straight from a game: the JVM waits for the helper to be gone.
        runCatching { Runtime.getRuntime().addShutdownHook(Thread { stop.join(2000) }) }
    }

    companion object {
        /** What happened to the last bottom-screen window, for Settings: null before any game. */
        @Volatile var lastStatus: String? = null

        fun helperExe(): File? {
            val dirs = listOfNotNull(System.getProperty("gbaduo.bin"), System.getenv("APPDIR")?.let { "$it/usr/bin" })
            return dirs.map { File(it, "gbaduo-bottom") }.firstOrNull { it.canExecute() }
        }

        fun describe(): String = when {
            helperExe() == null -> "Not available"
            lastStatus != null -> lastStatus!!
            File(ARMADA_RUN_BOTTOM).canExecute() && System.getenv("GBADUO_BOTTOM_DIRECT") != "1" -> "Through armada-run-bottom"
            else -> "Second display"
        }

        fun explain(): String = buildString {
            append("While a game runs, its companion (the pack's map, stats and buttons, or the blank art) is drawn on the bottom screen. ")
            append("On ArmadaOS it is opened with armada-run-bottom, so it also works in Steam Game Mode; elsewhere it opens a window on the second display. ")
            append("Touch on the bottom screen works like on Android. ")
            append("A game without a pack shows GBA DS's second screen for it, if GBA DS knows the game; that one does not react to touch. ")
            if (helperExe() == null) append("\n\nThe bottom screen helper (gbaduo-bottom) is missing from this build, so the companion can only be shown over the game (quick menu > Companion screen).")
            lastStatus?.let { append("\n\nLast game: $it.") }
            append("\n\nCompanion mode in Settings picks what it shows; Off leaves the bottom screen alone.")
        }
        private const val TAG = "BottomScreen"
        private const val ARMADA_RUN_BOTTOM = "/usr/bin/armada-run-bottom"
        private const val MAGIC = 0x31424E50
        private const val VERSION = 1
        const val MAX_W = 2048
        const val MAX_H = 2048
        private const val BUF_BYTES = MAX_W.toLong() * MAX_H * 4
        private const val PIXELS_OFF = 8192L
        private const val MAP_BYTES = PIXELS_OFF + 2 * BUF_BYTES
        private const val TOUCH_RING = 128
        private const val EXIT_NO_SCREEN = 3
        // pnb_header (runtime/src/pnl_bottom.h)
        private const val OFF_MAGIC = 0
        private const val OFF_VERSION = 4
        private const val OFF_HOST_PID = 8
        private const val OFF_HELPER_PID = 12
        private const val OFF_PANEL_W = 16
        private const val OFF_PANEL_H = 20
        private const val OFF_HELPER_READY = 24
        private const val OFF_QUIT = 28
        private const val OFF_FRAME_SEQ = 32
        private const val OFF_FRAME_W = 40
        private const val OFF_FRAME_H = 44
        private const val OFF_TOUCH_HEAD = 48
        private const val OFF_WHERE = 56
        private const val OFF_TOUCH = 120
    }
}
