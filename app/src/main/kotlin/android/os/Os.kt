package android.os

import java.util.concurrent.DelayQueue

object SystemClock {
    @JvmStatic fun elapsedRealtime(): Long = System.nanoTime() / 1_000_000
    @JvmStatic fun uptimeMillis(): Long = System.nanoTime() / 1_000_000
    @JvmStatic fun elapsedRealtimeNanos(): Long = System.nanoTime()
}

object Process {
    const val THREAD_PRIORITY_URGENT_DISPLAY = -8
    const val THREAD_PRIORITY_DISPLAY = -4
    const val THREAD_PRIORITY_AUDIO = -16
    const val THREAD_PRIORITY_URGENT_AUDIO = -19
    const val THREAD_PRIORITY_BACKGROUND = 10
    @JvmStatic fun setThreadPriority(priority: Int) {
        Thread.currentThread().priority = if (priority < 0) Thread.MAX_PRIORITY else if (priority > 0) Thread.MIN_PRIORITY else Thread.NORM_PRIORITY
    }
    @JvmStatic fun myPid(): Int = ProcessHandle.current().pid().toInt()
}

object Build {
    @JvmField val MODEL: String = "AYN Thor"
    @JvmField val MANUFACTURER: String = "AYN"
    @JvmField val DEVICE: String = "thor"
    object VERSION {
        @JvmField val SDK_INT = 35
        @JvmField val RELEASE = "Linux"
    }
    object VERSION_CODES {
        const val P = 28; const val Q = 29; const val R = 30; const val S = 31; const val TIRAMISU = 33; const val UPSIDE_DOWN_CAKE = 34
    }
}

/**
 * The main ("UI") thread of GBADuo for Linux is the SDL event loop; [Looper.getMainLooper] posts to it. Other loopers
 * are a thread of their own.
 */
class Looper private constructor(internal val post: (Long, Runnable) -> Unit, internal val removeAll: (Runnable) -> Unit, internal val isCurrent: () -> Boolean) {
    companion object {
        @Volatile private var main: Looper? = null
        /** Set once by the app: how to run work on its main thread. */
        fun installMain(post: (Long, Runnable) -> Unit, remove: (Runnable) -> Unit, isCurrent: () -> Boolean) {
            main = Looper(post, remove, isCurrent)
        }
        @JvmStatic fun getMainLooper(): Looper = main ?: fallback
        @JvmStatic fun myLooper(): Looper? = if (getMainLooper().isCurrent()) getMainLooper() else null
        private val fallback: Looper by lazy {
            val queue = java.util.concurrent.ScheduledThreadPoolExecutor(1) { r -> Thread(r, "main-fallback").apply { isDaemon = true } }
            val tasks = java.util.concurrent.ConcurrentHashMap<Runnable, MutableList<java.util.concurrent.ScheduledFuture<*>>>()
            Looper({ delay, r ->
                val f = queue.schedule({ tasks[r]?.removeIf { it.isDone }; r.run() }, delay, java.util.concurrent.TimeUnit.MILLISECONDS)
                tasks.getOrPut(r) { java.util.Collections.synchronizedList(ArrayList()) }.add(f)
            }, { r -> tasks.remove(r)?.forEach { it.cancel(false) } }, { Thread.currentThread().name == "main-fallback" })
        }
    }
    val thread: Thread? get() = null
}

open class Handler(private val looper: Looper = Looper.getMainLooper()) {
    fun post(r: Runnable): Boolean { looper.post(0, r); return true }
    fun postDelayed(r: Runnable, delayMillis: Long): Boolean { looper.post(delayMillis.coerceAtLeast(0), r); return true }
    fun removeCallbacks(r: Runnable) = looper.removeAll(r)
    fun removeCallbacksAndMessages(token: Any?) {}
    fun getLooper(): Looper = looper
}

class Bundle
