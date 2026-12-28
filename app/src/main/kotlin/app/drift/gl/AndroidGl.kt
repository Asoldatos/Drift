package app.drift.gl

import android.opengl.GLES30.*
import app.drift.core.Gl
import java.nio.ByteBuffer

class AndroidGl : Gl {
    private val one = IntArray(1)
    override fun program(vertex: String, fragment: String): Int {
        val p = glCreateProgram()
        for ((t, s) in listOf(GL_VERTEX_SHADER to vertex, GL_FRAGMENT_SHADER to fragment)) {
            val k = glCreateShader(t); glShaderSource(k, s); glCompileShader(k); glGetShaderiv(k, GL_COMPILE_STATUS, one, 0)
            check(one[0] != 0) { "shader: " + glGetShaderInfoLog(k) }; glAttachShader(p, k); glDeleteShader(k)
        }
        glLinkProgram(p); glGetProgramiv(p, GL_LINK_STATUS, one, 0); check(one[0] != 0) { "link: " + glGetProgramInfoLog(p) }; return p
    }
    override fun deleteProgram(p: Int) = glDeleteProgram(p)
    override fun attrib(p: Int, name: String) = glGetAttribLocation(p, name)
    override fun uniform(p: Int, name: String) = glGetUniformLocation(p, name)
    override fun use(p: Int) = glUseProgram(p)
    override fun matrix(loc: Int, m: FloatArray) = glUniformMatrix4fv(loc, 1, false, m, 0)
    override fun float4(loc: Int, a: Float, b: Float, c: Float, d: Float) = glUniform4f(loc, a, b, c, d)
    override fun int1(loc: Int, v: Int) = glUniform1i(loc, v)
    override fun texture(w: Int, h: Int, rgba: ByteBuffer): Int {
        while (glGetError() != GL_NO_ERROR) Unit
        glGenTextures(1, one, 0); val t = one[0]; glBindTexture(GL_TEXTURE_2D, t); glPixelStorei(GL_UNPACK_ALIGNMENT, 1)
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, rgba)
        val e = glGetError(); if (e != GL_NO_ERROR) { glDeleteTextures(1, one, 0); throw IllegalStateException("texture ${w}x$h: $e") }
        glGenerateMipmap(GL_TEXTURE_2D)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR); glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE); glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE); return t
    }
    override fun deleteTexture(t: Int) { one[0] = t; glDeleteTextures(1, one, 0) }
    override fun bindTexture(t: Int) { glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, t) }
    override fun mesh(attrib: Int, vertices: ByteBuffer, indices: ByteBuffer): IntArray {
        val a = IntArray(1); val b = IntArray(2); glGenVertexArrays(1, a, 0); glGenBuffers(2, b, 0); glBindVertexArray(a[0])
        glBindBuffer(GL_ARRAY_BUFFER, b[0]); glBufferData(GL_ARRAY_BUFFER, vertices.remaining(), vertices, GL_STATIC_DRAW)
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, b[1]); glBufferData(GL_ELEMENT_ARRAY_BUFFER, indices.remaining(), indices, GL_STATIC_DRAW)
        glEnableVertexAttribArray(attrib); glVertexAttribPointer(attrib, 3, GL_FLOAT, false, 20, 0); glEnableVertexAttribArray(5); glVertexAttribPointer(5, 2, GL_FLOAT, false, 20, 12)
        glBindVertexArray(0); return intArrayOf(a[0], b[0], b[1])
    }
    override fun deleteMesh(m: IntArray) { glDeleteVertexArrays(1, m, 0); glDeleteBuffers(2, m, 1) }
    override fun drawMesh(vao: Int, count: Int) { glBindVertexArray(vao); glDrawElements(GL_TRIANGLES, count, GL_UNSIGNED_INT, 0); glBindVertexArray(0) }
    override fun viewport(w: Int, h: Int) = glViewport(0, 0, w, h)
    override fun clear(r: Float, g: Float, b: Float) { glClearColor(r, g, b, 1f); glClear(GL_COLOR_BUFFER_BIT) }
    override fun blendPremultiplied() { glEnable(GL_BLEND); glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA) }
    override fun maxTextureSize(): Int { glGetIntegerv(GL_MAX_TEXTURE_SIZE, one, 0); return maxOf(2048, one[0]) }
}
