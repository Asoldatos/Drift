package app.drift.tools

import app.drift.core.Gl
import app.drift.core.Picture
import org.lwjgl.BufferUtils
import org.lwjgl.egl.EGL
import org.lwjgl.egl.EGL10
import org.lwjgl.egl.EGL14.*
import org.lwjgl.opengles.GLES
import org.lwjgl.opengles.GLES30.*
import org.lwjgl.system.MemoryStack
import java.nio.ByteBuffer

/** OpenGL ES 3 without a screen, drawn in software by Mesa. */
class DesktopGl : Gl {
    init {
        val display = eglGetDisplay(0L) // debug.sh sets EGL_PLATFORM=surfaceless
        MemoryStack.stackPush().use { st ->
            check(eglInitialize(display, st.mallocInt(1), st.mallocInt(1))) { "EGL init ${EGL10.eglGetError()}" }
            EGL.createDisplayCapabilities(display); eglBindAPI(EGL_OPENGL_ES_API)
            val cfg = st.mallocPointer(1); val n = st.mallocInt(1)
            eglChooseConfig(display, st.ints(EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, 0x40, EGL_NONE), cfg, n)
            val ctx = eglCreateContext(display, cfg[0], 0L, st.ints(EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE))
            check(eglMakeCurrent(display, 0L, 0L, ctx)) { "EGL current ${EGL10.eglGetError()}" }
        }
        GLES.createCapabilities()
        println("GL: " + glGetString(GL_RENDERER) + " / " + glGetString(GL_VERSION))
    }

    private var fbo = 0; private var colour = 0; private var fw = 0; private var fh = 0
    fun target(w: Int, h: Int) {
        if (w == fw && h == fh) return
        if (fbo != 0) { glDeleteFramebuffers(fbo); glDeleteRenderbuffers(colour) }
        fbo = glGenFramebuffers(); glBindFramebuffer(GL_FRAMEBUFFER, fbo); colour = glGenRenderbuffers(); glBindRenderbuffer(GL_RENDERBUFFER, colour)
        glRenderbufferStorage(GL_RENDERBUFFER, GL_RGBA8, w, h); glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, colour); fw = w; fh = h
    }
    fun read(): Picture {
        val b = BufferUtils.createByteBuffer(fw * fh * 4); glPixelStorei(GL_PACK_ALIGNMENT, 1); glReadPixels(0, 0, fw, fh, GL_RGBA, GL_UNSIGNED_BYTE, b)
        check(glGetError() == 0) { "GL error" }
        return Picture(fw, fh, IntArray(fw * fh) { i -> val o = ((fh - 1 - i / fw) * fw + i % fw) * 4
            (255 shl 24) or ((b.get(o).toInt() and 255) shl 16) or ((b.get(o + 1).toInt() and 255) shl 8) or (b.get(o + 2).toInt() and 255) })
    }

    override fun program(vertex: String, fragment: String): Int {
        val p = glCreateProgram()
        for ((t, s) in listOf(GL_VERTEX_SHADER to vertex, GL_FRAGMENT_SHADER to fragment)) {
            val k = glCreateShader(t); glShaderSource(k, s); glCompileShader(k); check(glGetShaderi(k, GL_COMPILE_STATUS) != 0) { glGetShaderInfoLog(k) }; glAttachShader(p, k)
        }
        glLinkProgram(p); check(glGetProgrami(p, GL_LINK_STATUS) != 0) { glGetProgramInfoLog(p) }; return p
    }
    override fun deleteProgram(p: Int) = glDeleteProgram(p)
    override fun attrib(p: Int, name: String) = glGetAttribLocation(p, name)
    override fun uniform(p: Int, name: String) = glGetUniformLocation(p, name)
    override fun use(p: Int) = glUseProgram(p)
    override fun matrix(loc: Int, m: FloatArray) = glUniformMatrix4fv(loc, false, m)
    override fun float4(loc: Int, a: Float, b: Float, c: Float, d: Float) = glUniform4f(loc, a, b, c, d)
    override fun int1(loc: Int, v: Int) = glUniform1i(loc, v)
    override fun texture(w: Int, h: Int, rgba: ByteBuffer): Int {
        val t = glGenTextures(); glBindTexture(GL_TEXTURE_2D, t); glPixelStorei(GL_UNPACK_ALIGNMENT, 1)
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, rgba); glGenerateMipmap(GL_TEXTURE_2D)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR); glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE); glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE); return t
    }
    override fun deleteTexture(t: Int) = glDeleteTextures(t)
    override fun bindTexture(t: Int) { glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, t) }
    override fun mesh(attrib: Int, vertices: ByteBuffer, indices: ByteBuffer): IntArray {
        val a = glGenVertexArrays(); glBindVertexArray(a); val v = glGenBuffers(); glBindBuffer(GL_ARRAY_BUFFER, v); glBufferData(GL_ARRAY_BUFFER, vertices, GL_STATIC_DRAW)
        val i = glGenBuffers(); glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, i); glBufferData(GL_ELEMENT_ARRAY_BUFFER, indices, GL_STATIC_DRAW)
        glEnableVertexAttribArray(attrib); glVertexAttribPointer(attrib, 3, GL_FLOAT, false, 20, 0L); glEnableVertexAttribArray(5); glVertexAttribPointer(5, 2, GL_FLOAT, false, 20, 12L)
        glBindVertexArray(0); return intArrayOf(a, v, i)
    }
    override fun deleteMesh(m: IntArray) { glDeleteVertexArrays(m[0]); glDeleteBuffers(m[1]); glDeleteBuffers(m[2]) }
    override fun drawMesh(vao: Int, count: Int) { glBindVertexArray(vao); glDrawElements(GL_TRIANGLES, count, GL_UNSIGNED_INT, 0L); glBindVertexArray(0) }
    override fun viewport(w: Int, h: Int) = glViewport(0, 0, w, h)
    override fun clear(r: Float, g: Float, b: Float) { glClearColor(r, g, b, 1f); glClear(GL_COLOR_BUFFER_BIT) }
    override fun blendPremultiplied() { glEnable(GL_BLEND); glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA) }
    override fun maxTextureSize() = glGetInteger(GL_MAX_TEXTURE_SIZE)
}
