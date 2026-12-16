package com.khumam.gbaduo.linux

import org.lwjgl.opengles.GLES20.*
import org.lwjgl.opengles.GLES30
import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer
import java.nio.FloatBuffer

/**
 * Draws RGBA textures (premultiplied alpha) as rectangles in window pixels: the Compose layers over the game. Upstream's
 * GameView keeps its texture bound and its program in use between frames, so every call here puts those back.
 */
object GlQuad {
    private val saved = IntArray(9)
    private fun save() {
        val v = IntArray(1)
        glGetIntegerv(GL_ACTIVE_TEXTURE, v); saved[0] = v[0]
        glActiveTexture(GL_TEXTURE0)
        glGetIntegerv(GL_TEXTURE_BINDING_2D, v); saved[1] = v[0]
        glGetIntegerv(GL_CURRENT_PROGRAM, v); saved[2] = v[0]
        glGetIntegerv(GL_FRAMEBUFFER_BINDING, v); saved[3] = v[0]
        glGetIntegerv(GL_ARRAY_BUFFER_BINDING, v); saved[4] = v[0]
        if (App.es3) {
            // The slang shader chain (ES3) leaves a vertex array object and pixel buffers bound: client-side vertices and
            // texture uploads from memory only work with neither.
            glGetIntegerv(GLES30.GL_VERTEX_ARRAY_BINDING, v); saved[5] = v[0]
            glGetIntegerv(GLES30.GL_PIXEL_UNPACK_BUFFER_BINDING, v); saved[6] = v[0]
            glGetIntegerv(GLES30.GL_UNPACK_ROW_LENGTH, v); saved[7] = v[0]
            GLES30.glBindVertexArray(0)
            glBindBuffer(GLES30.GL_PIXEL_UNPACK_BUFFER, 0)
            glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, 0)
        }
        glGetIntegerv(GL_UNPACK_ALIGNMENT, v); saved[8] = v[0]
    }
    private fun restore() {
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_2D, saved[1])
        glActiveTexture(saved[0])
        glUseProgram(saved[2])
        glBindFramebuffer(GL_FRAMEBUFFER, saved[3])
        glPixelStorei(GL_UNPACK_ALIGNMENT, saved[8])
        if (App.es3) {
            GLES30.glBindVertexArray(saved[5])
            glBindBuffer(GLES30.GL_PIXEL_UNPACK_BUFFER, saved[6])
            glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, saved[7])
        }
        glBindBuffer(GL_ARRAY_BUFFER, saved[4])
    }

    private var program = 0
    private var posLoc = 0
    private var rectLoc = -1
    private var texLoc = -1
    private var alphaLoc = -1
    private lateinit var quad: FloatBuffer

    fun init() {
        val vs = """
            attribute vec2 a_pos;
            uniform vec4 u_rect;
            varying vec2 v_uv;
            void main() {
                v_uv = vec2(a_pos.x, a_pos.y);
                vec2 p = u_rect.xy + a_pos * u_rect.zw;
                gl_Position = vec4(p.x * 2.0 - 1.0, 1.0 - p.y * 2.0, 0.0, 1.0);
            }
        """.trimIndent()
        val fs = """
            precision mediump float;
            varying vec2 v_uv;
            uniform sampler2D u_tex;
            uniform float u_alpha;
            void main() { gl_FragColor = texture2D(u_tex, v_uv) * u_alpha; }
        """.trimIndent()
        program = glCreateProgram()
        for ((type, src) in listOf(GL_VERTEX_SHADER to vs, GL_FRAGMENT_SHADER to fs)) {
            val s = glCreateShader(type)
            glShaderSource(s, src)
            glCompileShader(s)
            if (glGetShaderi(s, GL_COMPILE_STATUS) == 0) error("quad shader: " + glGetShaderInfoLog(s))
            glAttachShader(program, s)
        }
        glBindAttribLocation(program, 0, "a_pos")
        glLinkProgram(program)
        rectLoc = glGetUniformLocation(program, "u_rect")
        texLoc = glGetUniformLocation(program, "u_tex")
        alphaLoc = glGetUniformLocation(program, "u_alpha")
        quad = MemoryUtil.memAllocFloat(8).put(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)).flip()
    }

    /** [x], [y], [w], [h] in window pixels; the window is [winW] x [winH]. */
    fun draw(texture: Int, x: Float, y: Float, w: Float, h: Float, winW: Int, winH: Int, alpha: Float = 1f) {
        save()
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        glViewport(0, 0, winW, winH)
        glDisable(GL_SCISSOR_TEST)
        glEnable(GL_BLEND)
        glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
        glUseProgram(program)
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_2D, texture)
        glUniform1i(texLoc, 0)
        glUniform1f(alphaLoc, alpha)
        glUniform4f(rectLoc, x / winW, y / winH, w / winW, h / winH)
        glBindBuffer(GL_ARRAY_BUFFER, 0)
        glEnableVertexAttribArray(0)
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, quad)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
        glDisableVertexAttribArray(0)
        glDisable(GL_BLEND)
        restore()
    }

    fun newTexture(): Int {
        save()
        val t = glGenTextures()
        glBindTexture(GL_TEXTURE_2D, t)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        restore()
        return t
    }

    fun upload(texture: Int, w: Int, h: Int, rgba: ByteBuffer, sameSize: Boolean) {
        save()
        glBindTexture(GL_TEXTURE_2D, texture)
        glPixelStorei(GL_UNPACK_ALIGNMENT, 4)
        if (sameSize) glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, rgba)
        else glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, rgba)
        restore()
    }
}
