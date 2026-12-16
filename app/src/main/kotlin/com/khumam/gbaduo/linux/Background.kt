package com.khumam.gbaduo.linux

import java.util.concurrent.Executors

/**
 * Blocking work off the main thread: folder scans, ROM hashing, downloads. One thread for the library (scans stay in order),
 * a small pool for the network so a slow download does not hold up a scan.
 */
object Background {
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "gbaduo-io").apply { isDaemon = true } }
    private val net = Executors.newFixedThreadPool(2) { r -> Thread(r, "gbaduo-net").apply { isDaemon = true } }

    /** Runs [work] on the I/O thread, then [done] on the main thread with its result. */
    fun <T> io(work: () -> T, done: (Result<T>) -> Unit = {}) = io.execute {
        val r = runCatching(work)
        r.exceptionOrNull()?.let { android.util.Log.w("Background", "task failed", it) }
        runOnMain { done(r); App.requestDraw() }
    }

    /** As [io], on the network pool. */
    fun <T> net(work: () -> T, done: (Result<T>) -> Unit = {}) = net.execute {
        val r = runCatching(work)
        r.exceptionOrNull()?.let { android.util.Log.w("Background", "network task failed", it) }
        runOnMain { done(r); App.requestDraw() }
    }
}
