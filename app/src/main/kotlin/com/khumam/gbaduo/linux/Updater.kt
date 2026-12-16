package com.khumam.gbaduo.linux

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.khumam.gbaduo.BuildConfig
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Updates the AppImage from this port's GitHub releases, as Peanuts Native for Linux does: it asks GitHub for the newest
 * release when the library opens (Settings → Updates turns that off), always asks before downloading, checks the download's
 * SHA-256, keeps the previous version next to it as `<AppImage>.old`, puts the new file in place in one rename, and offers
 * to restart. Nothing is changed when any step fails.
 *
 * `GBADUO_UPDATE_REPO` (owner/name) or `GBADUO_UPDATE_URL` (the "latest release" JSON itself) point it elsewhere.
 */
object Updater {
    private const val TAG = "Updater"
    const val REPO = "christianball123/gba-duo-linux"
    private const val RECHECK_MS = 6L * 3600 * 1000

    val repo: String get() = System.getenv("GBADUO_UPDATE_REPO")?.takeIf { it.isNotBlank() } ?: REPO
    private val latestUrl: String get() = System.getenv("GBADUO_UPDATE_URL")?.takeIf { it.isNotBlank() }
        ?: "https://api.github.com/repos/$repo/releases/latest"
    val releasesPage: String get() = "github.com/$repo/releases"

    private val arch = when (System.getProperty("os.arch")) { "aarch64", "arm64" -> "aarch64"; else -> "x86_64" }
    private val assetName = "GBADuo-$arch.AppImage"

    /** The running build's version: the AppImage's VERSION (upstream version + build number), else upstream's. */
    val version: String by lazy {
        System.getenv("APPDIR")?.let { File(it, "usr/share/gbaduo/VERSION") }?.takeIf { it.isFile }
            ?.readText()?.trim()?.takeIf { it.isNotEmpty() } ?: BuildConfig.VERSION_NAME
    }

    /** The command line this run was started with, to start the new version the same way. */
    var argv: Array<String> = emptyArray()

    class Release(val version: String, val url: String, val shaUrl: String?, val size: Long, val notes: String)

    sealed class State {
        object Idle : State()
        object Checking : State()
        class UpToDate(val latest: String) : State()
        class Available(val release: Release) : State()
        class Failed(val why: String) : State()
        class Installed(val version: String) : State()
    }

    var state: State by mutableStateOf(State.Idle)
        private set

    private val prefs get() = App.context.getSharedPreferences("updates_linux", 0)

    var checkOnStart: Boolean
        get() = System.getenv("GBADUO_UPDATE_CHECK") != "0" && prefs.getBoolean("check_on_start", true)
        set(v) { prefs.edit().putBoolean("check_on_start", v).apply() }

    fun describe(): String = when (val s = state) {
        State.Idle -> "Not checked yet"
        State.Checking -> "Checking…"
        is State.UpToDate -> "Up to date"
        is State.Available -> "${s.release.version} available"
        is State.Failed -> "Could not check"
        is State.Installed -> "${s.version} installed: restart to use it"
    }

    // ---- checking -------------------------------------------------------------------------

    /** From the library: checks now and then, and offers a release the player has not turned down. */
    fun checkOnStartIfDue() {
        if (!checkOnStart || state == State.Checking || state is State.Installed) return
        val last = prefs.getLong("last_check", 0)
        val due = System.currentTimeMillis() - last > RECHECK_MS || state == State.Idle
        if (!due) return
        runCheck { s ->
            if (s is State.Available && prefs.getString("skipped", null) != s.release.version) offer(s.release, quiet = true)
        }
    }

    /** Settings → Updates → Check now: says what it found either way. */
    fun checkNow() = runCheck { s ->
        when (s) {
            is State.Available -> offer(s.release, quiet = false)
            is State.UpToDate -> App.overlay.message("Up to date", "GBADuo for Linux $version is the newest release.", "OK" to {})
            is State.Failed -> App.overlay.message("Could not check for updates", s.why, "OK" to {})
            else -> {}
        }
    }

    private fun runCheck(then: (State) -> Unit) {
        if (state == State.Checking) return
        state = State.Checking
        Background.net({ fetchLatest() }) { r ->
            prefs.edit().putLong("last_check", System.currentTimeMillis()).apply()
            state = r.fold(
                { rel -> if (newer(rel.version, version)) State.Available(rel) else State.UpToDate(rel.version) },
                { e -> State.Failed(e.message ?: e.toString()) },
            )
            then(state)
        }
    }

    private fun fetchLatest(): Release {
        val body = try {
            open(latestUrl, "application/vnd.github+json").use { it.readBytes().decodeToString() }
        } catch (e: HttpError) {
            throw IllegalStateException(if (e.code == 404) "GitHub has no release at $releasesPage (or the repository is private)." else "GitHub answered ${e.code}.")
        } catch (e: java.io.IOException) {
            throw IllegalStateException("GitHub could not be reached (${e.javaClass.simpleName}: ${e.message}). Are you online?")
        }
        val j = JSONObject(body)
        val tag = j.optString("tag_name").removePrefix("v").removePrefix("V")
        require(tag.isNotEmpty()) { "GitHub's answer had no release in it." }
        val assets = j.optJSONArray("assets") ?: throw IllegalStateException("Release $tag has no files.")
        var url: String? = null; var sha: String? = null; var size = 0L
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            when (a.optString("name")) {
                assetName -> { url = a.optString("browser_download_url"); size = a.optLong("size") }
                "$assetName.sha256" -> sha = a.optString("browser_download_url")
            }
        }
        return Release(tag, url ?: throw IllegalStateException("Release $tag has no $assetName."), sha, size, j.optString("body"))
    }

    /** Whether version [a] is newer than [b], comparing the dotted numbers. */
    fun newer(a: String, b: String): Boolean {
        fun parts(v: String) = v.removePrefix("v").split('.', '-').map { it.takeWhile(Char::isDigit).toLongOrNull() ?: 0L }
        val x = parts(a); val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val p = x.getOrElse(i) { 0 }; val q = y.getOrElse(i) { 0 }
            if (p != q) return p > q
        }
        return false
    }

    // ---- installing -----------------------------------------------------------------------

    private fun offer(r: Release, quiet: Boolean) {
        val size = if (r.size > 0) " (%.0f MB)".format(r.size / 1e6) else ""
        val notes = r.notes.trim().take(400).let { if (it.isEmpty()) "" else "\n\n$it" }
        val buttons = buildList {
            add("Update now" to { install(r) })
            add("Later" to {})
            if (quiet) add("Skip this version" to { prefs.edit().putString("skipped", r.version).apply() })
        }
        App.overlay.message("Update available", "GBADuo for Linux ${r.version}$size is out. You have $version.$notes",
            *buttons.toTypedArray(), cancelIndex = 1)
    }

    /** The running AppImage, when it can be replaced; else why not. */
    private fun target(): Result<File> {
        val path = System.getenv("APPIMAGE")
        val f = path?.let(::File)
        return when {
            f == null || !f.isFile -> Result.failure(IllegalStateException("This copy is not running from an AppImage file."))
            !f.absoluteFile.parentFile.canWrite() -> Result.failure(IllegalStateException("The folder ${f.absoluteFile.parent} is read-only for you."))
            else -> Result.success(f.absoluteFile)
        }
    }

    fun install(r: Release) {
        val ai = target().getOrElse {
            App.overlay.message("Cannot update here", "${it.message}\n\nDownload GBADuo for Linux ${r.version} from $releasesPage instead.", "OK" to {})
            return
        }
        val progress = Overlay.Progress("Updating to ${r.version}", "Starting the download…")
        App.overlay.show(progress)
        Background.net({ download(r, ai, progress) }) { res ->
            App.overlay.dismiss(progress)
            res.onSuccess {
                state = State.Installed(r.version)
                prefs.edit().remove("skipped").apply()
                App.overlay.message("Updated to ${r.version}",
                    "GBADuo for Linux ${r.version} is installed. Restart now to use it? Your games, saves and settings stay as they are.\n\n" +
                        "The previous version is kept as ${ai.name}.old.",
                    "Restart now" to ::restart, "Later" to {})
            }.onFailure { e ->
                if (progress.cancelled) toast("Update cancelled")
                else App.overlay.message("The update failed", "${e.message ?: e}\n\nNothing was changed.", "OK" to {})
            }
        }
    }

    private fun download(r: Release, ai: File, p: Overlay.Progress) {
        val tmp = File(ai.parentFile, ai.name + ".download")
        tmp.delete()
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var got = 0L
            var shown = 0L
            val started = System.nanoTime()
            open(r.url, "application/octet-stream").use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        if (p.cancelled) throw InterruptedException("cancelled")
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n); digest.update(buf, 0, n); got += n
                        val now = System.nanoTime()
                        if (now - shown > 250_000_000L) {
                            shown = now
                            val rate = got / ((now - started) / 1e9).coerceAtLeast(0.001)
                            val text = buildString {
                                append("Downloading %.1f".format(got / 1e6))
                                if (r.size > 0) append(" of %.1f".format(r.size / 1e6))
                                append(" MB · %.0f KB/s".format(rate / 1000))
                                if (r.size > got && rate > 0) { val left = ((r.size - got) / rate).toLong(); append(" · ~%d:%02d left".format(left / 60, left % 60)) }
                            }
                            p.update(text, if (r.size > 0) (got.toFloat() / r.size * 0.95f) else -1f)
                        }
                    }
                }
            }
            p.update("Checking the download", 0.97f)
            check(got >= 1 shl 20) { "The download is too small to be the AppImage (${got} bytes)." }
            check(r.size <= 0 || got == r.size) { "The download is incomplete: $got of ${r.size} bytes." }
            val have = digest.digest().joinToString("") { "%02x".format(it) }
            r.shaUrl?.let { url ->
                val want = open(url, "application/octet-stream").use { it.readBytes().decodeToString() }.trim().take(64).lowercase()
                check(want.length == 64 && want == have) { "The download is damaged (SHA-256 $have, expected $want)." }
            }
            android.util.Log.i(TAG, "downloaded ${r.version}: $got bytes, SHA-256 $have")
            tmp.setExecutable(true, false)
            val old = File(ai.parentFile, ai.name + ".old")
            old.delete()
            try { Files.createLink(old.toPath(), ai.toPath()) } catch (e: Exception) {
                runCatching { Files.copy(ai.toPath(), old.toPath(), StandardCopyOption.REPLACE_EXISTING) }
            }
            // The running copy stays mounted from its old file; the name now points at the new one.
            Files.move(tmp.toPath(), ai.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            android.util.Log.i(TAG, "updated ${ai.path} to ${r.version} (previous version: ${old.path})")
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
    }

    /** Starts the new AppImage once this process has ended, with the same command line, and quits. */
    fun restart() {
        val ai = target().getOrNull() ?: return
        val pid = ProcessHandle.current().pid()
        try {
            ProcessBuilder(listOf("/bin/sh", "-c", "while kill -0 $pid 2>/dev/null; do sleep 0.2; done; exec \"\$0\" \"\$@\"", ai.path) + argv)
                .inheritIO().start()
            App.quit()
        } catch (e: Exception) {
            App.overlay.message("Restart GBADuo", "The update is installed. Close GBADuo and open it again (${e.message}).", "OK" to {})
        }
    }

    // ---- http -----------------------------------------------------------------------------

    private class HttpError(val code: Int) : java.io.IOException("HTTP $code")

    private fun open(url: String, accept: String): java.io.InputStream {
        var u = URL(url)
        repeat(6) {
            val c = u.openConnection() as HttpURLConnection
            c.connectTimeout = 20_000
            c.readTimeout = 30_000
            c.instanceFollowRedirects = false
            c.setRequestProperty("Accept", accept)
            c.setRequestProperty("User-Agent", "gbaduo-linux/$version")
            when (val code = c.responseCode) {
                in 200..299 -> return c.inputStream
                301, 302, 303, 307, 308 -> { u = URL(u, c.getHeaderField("Location")); c.disconnect() }
                else -> { c.disconnect(); throw HttpError(code) }
            }
        }
        throw java.io.IOException("too many redirects")
    }
}
