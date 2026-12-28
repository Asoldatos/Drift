package app.drift.gl

import android.opengl.EGL14.*
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface

/** One OpenGL ES 3 context. [recordable] is for writing video. */
class Egl(recordable: Boolean = false) {
    private val display: EGLDisplay = eglGetDisplay(EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    private val context: EGLContext
    private val idle: EGLSurface
    private var surface: EGLSurface = EGL_NO_SURFACE

    init {
        val v = IntArray(2); check(eglInitialize(display, v, 0, v, 1)) { "eglInitialize" }
        val base = intArrayOf(EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL_SURFACE_TYPE, EGL_WINDOW_BIT or EGL_PBUFFER_BIT)
        val list = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
        eglChooseConfig(display, (if (recordable) base + intArrayOf(0x3142, 1) else base) + EGL_NONE, 0, list, 0, 1, n, 0)
        config = checkNotNull(list[0]) { "no EGL config" }
        context = eglCreateContext(display, config, EGL_NO_CONTEXT, intArrayOf(EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE), 0)
        check(context != EGL_NO_CONTEXT) { "no EGL context" }
        idle = eglCreatePbufferSurface(display, config, intArrayOf(EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE), 0)
        check(eglMakeCurrent(display, idle, idle, context)) { "eglMakeCurrent" }
    }

    fun attach(window: Any) {
        detach(); surface = eglCreateWindowSurface(display, config, window, intArrayOf(EGL_NONE), 0)
        check(surface != EGL_NO_SURFACE) { "no window surface ${eglGetError()}" }; check(eglMakeCurrent(display, surface, surface, context)) { "eglMakeCurrent" }
    }
    fun pbuffer(w: Int, h: Int) {
        detach(); surface = eglCreatePbufferSurface(display, config, intArrayOf(EGL_WIDTH, w, EGL_HEIGHT, h, EGL_NONE), 0)
        check(surface != EGL_NO_SURFACE); check(eglMakeCurrent(display, surface, surface, context))
    }
    fun detach() { if (surface != EGL_NO_SURFACE) { eglMakeCurrent(display, idle, idle, context); eglDestroySurface(display, surface); surface = EGL_NO_SURFACE } }

    enum class Swap { OK, SURFACE_GONE, CONTEXT_LOST }
    fun swap(): Swap = if (eglSwapBuffers(display, surface)) Swap.OK else if (eglGetError() == EGL_CONTEXT_LOST) Swap.CONTEXT_LOST else Swap.SURFACE_GONE
    fun time(nanos: Long) { EGLExt.eglPresentationTimeANDROID(display, surface, nanos) }
    fun release() {
        eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT); if (surface != EGL_NO_SURFACE) eglDestroySurface(display, surface)
        eglDestroySurface(display, idle); eglDestroyContext(display, context); eglReleaseThread()
    }
}
