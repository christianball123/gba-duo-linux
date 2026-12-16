package javax.microedition.khronos.egl

/** Types only: GBADuo for Linux makes its GL context with SDL, so EGL objects never reach upstream's code. */
open class EGLConfig
open class EGLContext
open class EGLDisplay
open class EGLSurface

interface EGL
interface EGL10 : EGL {
    fun eglCreateContext(display: EGLDisplay, config: EGLConfig, share: EGLContext, attribs: IntArray?): EGLContext
    fun eglDestroyContext(display: EGLDisplay, context: EGLContext): Boolean
    companion object {
        const val EGL_NONE = 0x3038
        val EGL_NO_CONTEXT = EGLContext()
        val EGL_NO_DISPLAY = EGLDisplay()
        val EGL_NO_SURFACE = EGLSurface()
    }
}
