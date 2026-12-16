package com.khumam.gbaduo.linux

import android.os.Looper
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Delay
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.InternalCoroutinesApi
import java.util.PriorityQueue
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext

/**
 * The app's one UI thread: the SDL event loop. Android's main Looper, Compose's coroutines and every screen run here;
 * other threads hand work over with [post].
 */
object MainThread {
    lateinit var thread: Thread
        private set

    private class Task(val at: Long, val seq: Long, val r: Runnable) : Comparable<Task> {
        override fun compareTo(other: Task): Int = if (at != other.at) at.compareTo(other.at) else seq.compareTo(other.seq)
    }

    private val incoming = ConcurrentLinkedQueue<Task>()
    private val removed = ConcurrentLinkedQueue<Runnable>()
    private val timed = PriorityQueue<Task>()
    private var seq = 0L
    @Volatile var wake: () -> Unit = {}

    fun install() {
        thread = Thread.currentThread()
        Looper.installMain({ delay, r -> post(r, delay) }, { r -> remove(r) }, { isCurrent })
    }

    val isCurrent: Boolean get() = ::thread.isInitialized && Thread.currentThread() === thread

    fun post(r: Runnable, delayMs: Long = 0) {
        val at = System.nanoTime() + delayMs.coerceAtLeast(0) * 1_000_000
        synchronized(this) { incoming += Task(at, seq++, r) }
        wake()
    }

    fun remove(r: Runnable) { removed += r; wake() }

    /** On the main thread: runs what is due. Returns nanoseconds until the next timed task (Long.MAX_VALUE: none). */
    fun runPending(): Long {
        while (true) incoming.poll()?.let { timed += it } ?: break
        while (true) {
            val r = removed.poll() ?: break
            timed.removeIf { it.r === r }
        }
        val now = System.nanoTime()
        var ran = 0
        while (ran < 500) {
            val head = timed.peek() ?: break
            if (head.at > now) break
            timed.poll()
            ran++
            try { head.r.run() } catch (t: Throwable) { System.err.println("E/MainThread: ${t.stackTraceToString()}") }
        }
        val next = timed.peek() ?: return if (incoming.isEmpty()) Long.MAX_VALUE else 0
        return (next.at - System.nanoTime()).coerceAtLeast(0)
    }
}

/** Compose's and the screens' coroutines, on [MainThread]. */
@OptIn(InternalCoroutinesApi::class)
object MainDispatcher : CoroutineDispatcher(), Delay {
    override fun dispatch(context: CoroutineContext, block: Runnable) = MainThread.post(block)
    override fun isDispatchNeeded(context: CoroutineContext): Boolean = !MainThread.isCurrent
    override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
        val r = Runnable { with(continuation) { resumeUndispatched(Unit) } }
        MainThread.post(r, timeMillis)
        continuation.invokeOnCancellation { MainThread.remove(r) }
    }
    override fun invokeOnTimeout(timeMillis: Long, block: Runnable, context: CoroutineContext): DisposableHandle {
        MainThread.post(block, timeMillis)
        return DisposableHandle { MainThread.remove(block) }
    }
}

fun runOnMain(block: () -> Unit) = if (MainThread.isCurrent) block() else MainThread.post(Runnable(block))
