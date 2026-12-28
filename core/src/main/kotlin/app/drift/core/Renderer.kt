package app.drift.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** The few OpenGL ES 3 calls the renderer needs, so the same code runs on the phone and in the desktop debug tool. */
interface Gl {
    fun program(vertex: String, fragment: String): Int
    fun deleteProgram(p: Int)
    fun attrib(p: Int, name: String): Int
    fun uniform(p: Int, name: String): Int
    fun use(p: Int)
    fun matrix(loc: Int, m: FloatArray)
    fun float4(loc: Int, a: Float, b: Float, c: Float, d: Float)
    fun int1(loc: Int, v: Int)
    /** Premultiplied RGBA, linear filtering, clamped, with mipmaps. */
    fun texture(w: Int, h: Int, rgba: ByteBuffer): Int
    fun deleteTexture(t: Int)
    fun bindTexture(t: Int)
    /** Creates a vertex array with a float buffer (x, y, depth, u, v; u and v go to attribute 5) and an unsigned int index buffer. Returns vao, vbo, ibo. */
    fun mesh(attrib: Int, vertices: ByteBuffer, indices: ByteBuffer): IntArray
    fun deleteMesh(m: IntArray)
    fun drawMesh(vao: Int, count: Int)
    fun viewport(w: Int, h: Int)
    fun clear(r: Float, g: Float, b: Float)
    fun blendPremultiplied()
    fun maxTextureSize(): Int
}

/** Draws a [Scene]: one displaced mesh per sheet, back to front, seen by a real perspective camera. */
class Renderer(private val gl: Gl) {
    private class Sheet(val tex: Int, val mesh: IntArray, val count: Int)

    private var program = 0; private var uMat = 0; private var uTint = 0; private var aPos = 0
    var scene: Scene? = null; private set
    private val sheets = ArrayList<Sheet>()
    private var overlay: Sheet? = null; /** 0 hides the overlay. */
    var overlayAlpha = 1f

    fun init() {
        program = gl.program(VERTEX, FRAGMENT); uMat = gl.uniform(program, "uMat"); uTint = gl.uniform(program, "uTint"); aPos = gl.attrib(program, "aPos")
        gl.use(program); gl.int1(gl.uniform(program, "uTex"), 0); gl.blendPremultiplied()
    }

    /** Uploads a scene, replacing the current one. */
    fun load(s: Scene) {
        clearSheets()
        for (l in s.layers) {
            val limit = gl.maxTextureSize(); var w = l.w; var h = l.h; var b = l.rgba
            while (w > limit || h > limit) { b = half(b, w, h); w = max(1, w / 2); h = max(1, h / 2) }
            b.position(0); sheets += sheet(s, l.x.toFloat(), l.y.toFloat(), l.w.toFloat(), l.h.toFloat(), l.depth, gl.texture(w, h, b))
        }
        scene = s
    }

    /** An extra picture between the background and the subject (the depth clock). Centre and size are in photo short sides, y up. */
    fun setOverlay(w: Int, h: Int, rgba: ByteBuffer?, cx: Float, cy: Float, width: Float, depth: Float) {
        overlay?.let { free(it) }; overlay = null
        val s = scene ?: return; if (rgba == null) return
        val pw = width * s.short; val ph = pw * h / w
        val flat = Plane(2, 2, FloatArray(4) { depth })
        overlay = sheet(s, cx * s.short + s.w / 2f - pw / 2, s.h / 2f - cy * s.short - ph / 2, pw, ph, flat, gl.texture(w, h, rgba))
    }

    private fun sheet(s: Scene, lx: Float, ly: Float, lw: Float, lh: Float, g: Plane, tex: Int): Sheet {
        val v = ByteBuffer.allocateDirect(g.w * g.h * 5 * 4).order(ByteOrder.nativeOrder())
        for (y in 0 until g.h) for (x in 0 until g.w) {
            val u = x / (g.w - 1f); val t = y / (g.h - 1f)
            v.putFloat((lx + u * lw - s.w / 2f) / s.short); v.putFloat((s.h / 2f - ly - t * lh) / s.short); v.putFloat(g[x, y]); v.putFloat(u); v.putFloat(t)
        }
        v.position(0)
        val n = (g.w - 1) * (g.h - 1) * 6; val i = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder())
        for (y in 0 until g.h - 1) for (x in 0 until g.w - 1) { val a = y * g.w + x; for (q in intArrayOf(a, a + g.w, a + 1, a + 1, a + g.w, a + g.w + 1)) i.putInt(q) }
        i.position(0)
        return Sheet(tex, gl.mesh(aPos, v, i), n)
    }

    /**
     * @param ex,ey eye position in -1..1, scaled to the limits of this scene and framing
     * @param dim 1 is normal, 0 is black
     */
    fun draw(a: Adjust, ex: Float, ey: Float, screenW: Int, screenH: Int, dim: Float = 1f, amount: Float = 1f) {
        gl.viewport(screenW, screenH); val s = scene
        if (s == null) { gl.clear(.04f, .04f, .05f); return }
        gl.clear((s.average shr 16 and 255) / 255f * dim, (s.average shr 8 and 255) / 255f * dim, (s.average and 255) / 255f * dim)
        val v = Framing.view(s, a, screenW, screenH); val lim = Framing.limits(s, a, v)
        gl.use(program); gl.matrix(uMat, matrix(v, Framing.focus(s, a), ex * lim[0] * amount, ey * lim[1] * amount)); gl.float4(uTint, dim, dim, dim, 1f)
        for ((k, q) in sheets.withIndex()) {
            gl.bindTexture(q.tex); gl.drawMesh(q.mesh[0], q.count)
            if (k == 0 && overlayAlpha > 0f) overlay?.let {
                val o = overlayAlpha; gl.float4(uTint, o * dim, o * dim, o * dim, o); gl.bindTexture(it.tex); gl.drawMesh(it.mesh[0], it.count); gl.float4(uTint, dim, dim, dim, 1f)
            }
        }
    }

    fun release() { clearSheets(); if (program != 0) gl.deleteProgram(program); program = 0 }
    /** After the graphics context was lost there is nothing left to delete. */
    fun forget() { sheets.clear(); overlay = null; scene = null; program = 0 }
    /** Frees the scene but keeps the renderer usable. */
    fun clear() = clearSheets()
    private fun clearSheets() { sheets.forEach { free(it) }; sheets.clear(); overlay?.let { free(it) }; overlay = null; scene = null }
    private fun free(s: Sheet) { gl.deleteTexture(s.tex); gl.deleteMesh(s.mesh) }

    companion object {
        /**
         * Camera on an arc of radius 1 around the focus point, with the photo plane as its window, so anything at the
         * focus depth stays exactly still. A vertex (x, y, d) stands at distance Z = 1 / (1 + K (d - focus)), scaled
         * outwards by Z so that it covers the same pixels as in the photo when the eye is in the middle.
         *
         * The result maps (x, y, d, 1) / (1 + K (d - focus)) straight to clip space; multiplying by that positive
         * number is allowed in homogeneous coordinates, which makes the whole thing one ordinary 4x4 matrix.
         */
        fun matrix(v: View, focus: Float, ex: Float, ey: Float): FloatArray {
            val k = Framing.K; val dist = sqrt(max(.5f, 1 - ex * ex - ey * ey)); val back = 1 - dist // eye z relative to the resting eye
            // World: P = (x Z, y Z, -Z), homogeneous (x, y, -1, q) with q = 1/Z = (1 - K f) + K d.
            val q0 = 1 - k * focus
            // Eye at (ex, ey, -back); window plane at z = -1, so its distance is dist.
            // screen = eye + (P - eye) * dist / depthFromEye, with depthFromEye = Z - back.
            // Times 1/Z: w = 1 - back q ; X = x - ex q ; screen.x * w = ex w + dist X
            // = ex (1 - back q) + dist x - dist ex q = dist x + ex - ex q (back + dist) = dist x + ex (1 - q)
            val m = FloatArray(16)
            // rows: clip.x = (dist x + ex (1 - q) - cx w) / hw, column-major storage
            fun row(r: Int, cx: Float, cd: Float, c1: Float, cy: Float) { m[r] = cx; m[4 + r] = cy; m[8 + r] = cd; m[12 + r] = c1 }
            val wd = -back * k; val w1 = 1 - back * q0
            row(0, dist / v.hw, (-ex * k - v.cx * wd) / v.hw, (ex * (1 - q0) - v.cx * w1) / v.hw, 0f)
            row(1, 0f, (-ey * k - v.cy * wd) / v.hh, (ey * (1 - q0) - v.cy * w1) / v.hh, dist / v.hh)
            row(2, 0f, 0f, 0f, 0f)
            row(3, 0f, wd, w1, 0f)
            return m
        }

        private fun half(b: ByteBuffer, w: Int, h: Int): ByteBuffer {
            val w2 = max(1, w / 2); val h2 = max(1, h / 2); val o = ByteBuffer.allocateDirect(w2 * h2 * 4).order(ByteOrder.nativeOrder())
            for (y in 0 until h2) for (x in 0 until w2) for (c in 0..3) {
                val x1 = min(w - 1, 2 * x + 1); val y1 = min(h - 1, 2 * y + 1)
                fun p(i: Int, j: Int) = b.get((j * w + i) * 4 + c).toInt() and 255
                o.put((y * w2 + x) * 4 + c, ((p(2 * x, 2 * y) + p(x1, 2 * y) + p(2 * x, y1) + p(x1, y1) + 2) / 4).toByte())
            }
            return o
        }

        const val VERTEX = """#version 300 es
in vec3 aPos;
layout(location = 5) in vec2 aUv;
uniform mat4 uMat;
out vec2 vUv;
void main() { gl_Position = uMat * vec4(aPos, 1.0); vUv = aUv; }"""

        const val FRAGMENT = """#version 300 es
precision highp float;
uniform sampler2D uTex;
uniform vec4 uTint;
in vec2 vUv;
out vec4 colour;
void main() { colour = texture(uTex, vUv) * uTint; }"""
    }
}
