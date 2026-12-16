package android.opengl

import android.content.Context
import android.util.AttributeSet
import java.util.concurrent.ConcurrentLinkedQueue
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLContext
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.opengles.GL10

/**
 * GBADuo for Linux: Android's GLSurfaceView, driven by the player's window instead of a thread of its own. The window
 * (linux/PlayerScreen) makes its GL ES context current on the main thread and calls [drawFrame] once per display refresh;
 * the renderer gets onSurfaceCreated / onSurfaceChanged / onDrawFrame there, as on Android.
 */
open class GLSurfaceView(val context: Context, attrs: AttributeSet? = null) {
    interface Renderer {
        fun onSurfaceCreated(gl: GL10?, config: EGLConfig?)
        fun onSurfaceChanged(gl: GL10?, width: Int, height: Int)
        fun onDrawFrame(gl: GL10?)
    }

    interface EGLContextFactory {
        fun createContext(egl: EGL10, display: EGLDisplay, config: EGLConfig): EGLContext
        fun destroyContext(egl: EGL10, display: EGLDisplay, context: EGLContext)
    }

    private var renderer: Renderer? = null
    private val events = ConcurrentLinkedQueue<Runnable>()
    @Volatile private var dirty = true
    private var created = false
    private var width = 0
    private var height = 0
    var renderMode: Int = RENDERMODE_CONTINUOUSLY

    fun setEGLContextClientVersion(version: Int) {}
    fun setEGLContextFactory(factory: EGLContextFactory) {}
    fun setPreserveEGLContextOnPause(preserve: Boolean) {}
    fun setRenderer(renderer: Renderer) { this.renderer = renderer }
    fun requestRender() { dirty = true }
    fun queueEvent(r: Runnable) { events += r; dirty = true }
    open fun onPause() {}
    open fun onResume() { dirty = true }
    open fun onDetachedFromWindow() {}

    /** Whether a frame is waiting to be drawn. */
    val needsDraw: Boolean get() = dirty || renderMode == RENDERMODE_CONTINUOUSLY || events.isNotEmpty()

    /**
     * On the thread with the GL context current: the context is new ([contextLost] after it was recreated) or the
     * surface is [w] x [h]. Draws if anything asked for it, or [force]. Returns whether it drew.
     */
    fun drawFrame(w: Int, h: Int, force: Boolean = false, contextLost: Boolean = false): Boolean {
        val r = renderer ?: return false
        if (!created || contextLost) {
            r.onSurfaceCreated(null, null)
            created = true
            width = -1
        }
        if (w != width || h != height) {
            width = w; height = h
            r.onSurfaceChanged(null, w, h)
            dirty = true
        }
        while (true) events.poll()?.run() ?: break
        if (!force && !needsDraw) return false
        dirty = false
        r.onDrawFrame(null)
        return true
    }

    /** The GL context is going away: the next [drawFrame] starts with onSurfaceCreated again. */
    fun surfaceDestroyed() { created = false }

    companion object {
        const val RENDERMODE_WHEN_DIRTY = 0
        const val RENDERMODE_CONTINUOUSLY = 1
    }
}
