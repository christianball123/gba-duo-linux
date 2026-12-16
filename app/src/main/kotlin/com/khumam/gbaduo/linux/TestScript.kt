package com.khumam.gbaduo.linux

import android.view.KeyEvent
import org.lwjgl.opengles.GLES20.*
import org.lwjgl.system.MemoryUtil
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * For tests and screenshots (CI, and checking the app without a Thor): GBADUO_SCRIPT="1.5:A 2:DOWN 3:shot=/tmp/a.png 4:quit"
 * presses buttons (A B X Y L R L2 R2 START SELECT UP DOWN LEFT RIGHT BACK), saves the window as PNG and quits, each at a
 * time in seconds from start.
 */
object TestScript {
    private class Step(val at: Long, val what: String)
    private val steps = ArrayList<Step>()
    private val start = System.nanoTime()
    private var shotPending: String? = null
    private val releases = ArrayList<Pair<Long, Int>>()

    init {
        System.getenv("GBADUO_SCRIPT")?.split(' ', ';', '\n')?.filter { it.contains(':') }?.forEach { s ->
            val (t, w) = s.split(':', limit = 2)
            steps += Step(start + (t.toDouble() * 1e9).toLong(), w)
        }
        steps.sortBy { it.at }
    }

    val active: Boolean get() = steps.isNotEmpty() || releases.isNotEmpty()

    fun tick(out: MutableList<Input.Key>) {
        val now = System.nanoTime()
        releases.removeAll { (at, code) -> if (at <= now) { Input.inject(code, false, out); true } else false }
        while (steps.isNotEmpty() && steps[0].at <= now) {
            val s = steps.removeAt(0)
            when {
                s.what == "quit" -> App.quit()
                s.what.startsWith("shot=") -> { shotPending = s.what.removePrefix("shot="); App.requestDraw() }
                s.what.startsWith("hold=") -> {
                    val (name, ms) = s.what.removePrefix("hold=").split(',')
                    code(name)?.let { Input.inject(it, true, out); releases += (now + ms.toLong() * 1_000_000) to it }
                }
                else -> code(s.what)?.let { Input.inject(it, true, out); releases += (now + 80_000_000L) to it }
            }
        }
    }

    /** After drawing, before the swap. */
    fun afterDraw(w: Int, h: Int) {
        val path = shotPending ?: return
        shotPending = null
        val buf = MemoryUtil.memAlloc(w * h * 4)
        glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, buf)
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until h) for (x in 0 until w) {
            val i = ((h - 1 - y) * w + x) * 4
            img.setRGB(x, y, ((buf.get(i).toInt() and 255) shl 16) or ((buf.get(i + 1).toInt() and 255) shl 8) or (buf.get(i + 2).toInt() and 255))
        }
        MemoryUtil.memFree(buf)
        File(path).parentFile?.mkdirs()
        ImageIO.write(img, "png", File(path))
        android.util.Log.i("TestScript", "screenshot $path")
    }

    private fun code(name: String): Int? = when (name.uppercase()) {
        "A" -> KeyEvent.KEYCODE_BUTTON_A; "B" -> KeyEvent.KEYCODE_BUTTON_B
        "X" -> KeyEvent.KEYCODE_BUTTON_X; "Y" -> KeyEvent.KEYCODE_BUTTON_Y
        "L" -> KeyEvent.KEYCODE_BUTTON_L1; "R" -> KeyEvent.KEYCODE_BUTTON_R1
        "L2" -> KeyEvent.KEYCODE_BUTTON_L2; "R2" -> KeyEvent.KEYCODE_BUTTON_R2
        "START" -> KeyEvent.KEYCODE_BUTTON_START; "SELECT" -> KeyEvent.KEYCODE_BUTTON_SELECT
        "UP" -> KeyEvent.KEYCODE_DPAD_UP; "DOWN" -> KeyEvent.KEYCODE_DPAD_DOWN
        "LEFT" -> KeyEvent.KEYCODE_DPAD_LEFT; "RIGHT" -> KeyEvent.KEYCODE_DPAD_RIGHT
        "BACK" -> KeyEvent.KEYCODE_BACK
        else -> null
    }
}
