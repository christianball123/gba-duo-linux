package android.opengl

import org.lwjgl.opengles.GLES20 as L2
import org.lwjgl.opengles.GLES30 as L3
import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.ShortBuffer

/**
 * GBADuo for Linux: Android's GLES20 calls upstream's GameView makes, passed to the GL ES context SDL made current
 * (through LWJGL). Android's (array, offset) forms become LWJGL's arrays.
 */
open class GLES20 {
    companion object {
        const val GL_NO_ERROR = 0
        const val GL_CLAMP_TO_EDGE = 0x812F
        const val GL_COLOR_ATTACHMENT0 = 0x8CE0
        const val GL_COLOR_BUFFER_BIT = 0x4000
        const val GL_COMPILE_STATUS = 0x8B81
        const val GL_FLOAT = 0x1406
        const val GL_FRAGMENT_SHADER = 0x8B30
        const val GL_VERTEX_SHADER = 0x8B31
        const val GL_FRAMEBUFFER = 0x8D40
        const val GL_FRAMEBUFFER_COMPLETE = 0x8CD5
        const val GL_LINEAR = 0x2601
        const val GL_NEAREST = 0x2600
        const val GL_LINK_STATUS = 0x8B82
        const val GL_RGB = 0x1907
        const val GL_RGBA = 0x1908
        const val GL_SCISSOR_TEST = 0x0C11
        const val GL_BLEND = 0x0BE2
        const val GL_SRC_ALPHA = 0x0302
        const val GL_ONE_MINUS_SRC_ALPHA = 0x0303
        const val GL_ONE = 1
        const val GL_TEXTURE0 = 0x84C0
        const val GL_TEXTURE1 = 0x84C1
        const val GL_TEXTURE2 = 0x84C2
        const val GL_TEXTURE_2D = 0x0DE1
        const val GL_TEXTURE_MAG_FILTER = 0x2800
        const val GL_TEXTURE_MIN_FILTER = 0x2801
        const val GL_TEXTURE_WRAP_S = 0x2802
        const val GL_TEXTURE_WRAP_T = 0x2803
        const val GL_TRIANGLE_STRIP = 0x0005
        const val GL_TRIANGLES = 0x0004
        const val GL_UNSIGNED_BYTE = 0x1401
        const val GL_VIEWPORT = 0x0BA2
        const val GL_ARRAY_BUFFER = 0x8892

        @JvmStatic fun glActiveTexture(texture: Int) = L2.glActiveTexture(texture)
        @JvmStatic fun glAttachShader(program: Int, shader: Int) = L2.glAttachShader(program, shader)
        @JvmStatic fun glBindFramebuffer(target: Int, fb: Int) = L2.glBindFramebuffer(target, fb)
        @JvmStatic fun glBindTexture(target: Int, tex: Int) = L2.glBindTexture(target, tex)
        @JvmStatic fun glBindBuffer(target: Int, buffer: Int) = L2.glBindBuffer(target, buffer)
        @JvmStatic fun glBlendFunc(s: Int, d: Int) = L2.glBlendFunc(s, d)
        @JvmStatic fun glCheckFramebufferStatus(target: Int): Int = L2.glCheckFramebufferStatus(target)
        @JvmStatic fun glClear(mask: Int) = L2.glClear(mask)
        @JvmStatic fun glClearColor(r: Float, g: Float, b: Float, a: Float) = L2.glClearColor(r, g, b, a)
        @JvmStatic fun glCompileShader(shader: Int) = L2.glCompileShader(shader)
        @JvmStatic fun glCopyTexSubImage2D(target: Int, level: Int, xoff: Int, yoff: Int, x: Int, y: Int, w: Int, h: Int) =
            L2.glCopyTexSubImage2D(target, level, xoff, yoff, x, y, w, h)
        @JvmStatic fun glCreateProgram(): Int = L2.glCreateProgram()
        @JvmStatic fun glCreateShader(type: Int): Int = L2.glCreateShader(type)
        @JvmStatic fun glDeleteProgram(p: Int) = L2.glDeleteProgram(p)
        @JvmStatic fun glDeleteShader(s: Int) = L2.glDeleteShader(s)
        @JvmStatic fun glDeleteTextures(n: Int, textures: IntArray, offset: Int) = L2.glDeleteTextures(textures.copyOfRange(offset, offset + n))
        @JvmStatic fun glDeleteFramebuffers(n: Int, fbs: IntArray, offset: Int) = L2.glDeleteFramebuffers(fbs.copyOfRange(offset, offset + n))
        @JvmStatic fun glDisable(cap: Int) = L2.glDisable(cap)
        @JvmStatic fun glEnable(cap: Int) = L2.glEnable(cap)
        @JvmStatic fun glDrawArrays(mode: Int, first: Int, count: Int) = L2.glDrawArrays(mode, first, count)
        @JvmStatic fun glEnableVertexAttribArray(i: Int) = L2.glEnableVertexAttribArray(i)
        @JvmStatic fun glDisableVertexAttribArray(i: Int) = L2.glDisableVertexAttribArray(i)
        @JvmStatic fun glFramebufferTexture2D(target: Int, attachment: Int, textarget: Int, texture: Int, level: Int) =
            L2.glFramebufferTexture2D(target, attachment, textarget, texture, level)
        @JvmStatic fun glGenFramebuffers(n: Int, out: IntArray, offset: Int) {
            val a = IntArray(n); L2.glGenFramebuffers(a); a.copyInto(out, offset)
        }
        @JvmStatic fun glGenTextures(n: Int, out: IntArray, offset: Int) {
            val a = IntArray(n); L2.glGenTextures(a); a.copyInto(out, offset)
        }
        @JvmStatic fun glGetAttribLocation(p: Int, name: String): Int = L2.glGetAttribLocation(p, name)
        @JvmStatic fun glGetError(): Int = L2.glGetError()
        @JvmStatic fun glGetIntegerv(pname: Int, out: IntArray, offset: Int) {
            val a = IntArray(maxOf(4, out.size - offset)); L2.glGetIntegerv(pname, a)
            a.copyInto(out, offset, 0, out.size - offset)
        }
        @JvmStatic fun glGetProgramInfoLog(p: Int): String = L2.glGetProgramInfoLog(p)
        @JvmStatic fun glGetProgramiv(p: Int, pname: Int, out: IntArray, offset: Int) { out[offset] = L2.glGetProgrami(p, pname) }
        @JvmStatic fun glGetShaderInfoLog(s: Int): String = L2.glGetShaderInfoLog(s)
        @JvmStatic fun glGetShaderiv(s: Int, pname: Int, out: IntArray, offset: Int) { out[offset] = L2.glGetShaderi(s, pname) }
        @JvmStatic fun glGetUniformLocation(p: Int, name: String): Int = L2.glGetUniformLocation(p, name)
        @JvmStatic fun glLinkProgram(p: Int) = L2.glLinkProgram(p)
        @JvmStatic fun glScissor(x: Int, y: Int, w: Int, h: Int) = L2.glScissor(x, y, w, h)
        @JvmStatic fun glShaderSource(s: Int, source: String) = L2.glShaderSource(s, source)
        @JvmStatic fun glTexImage2D(target: Int, level: Int, internal: Int, w: Int, h: Int, border: Int, format: Int, type: Int, pixels: Buffer?) =
            when (pixels) {
                null -> L2.glTexImage2D(target, level, internal, w, h, border, format, type, null as ByteBuffer?)
                is ByteBuffer -> L2.glTexImage2D(target, level, internal, w, h, border, format, type, pixels)
                is IntBuffer -> L2.glTexImage2D(target, level, internal, w, h, border, format, type, pixels)
                is ShortBuffer -> L2.glTexImage2D(target, level, internal, w, h, border, format, type, pixels)
                is FloatBuffer -> L2.glTexImage2D(target, level, internal, w, h, border, format, type, pixels)
                else -> error("buffer type")
            }
        @JvmStatic fun glTexParameteri(target: Int, pname: Int, param: Int) = L2.glTexParameteri(target, pname, param)
        @JvmStatic fun glTexSubImage2D(target: Int, level: Int, x: Int, y: Int, w: Int, h: Int, format: Int, type: Int, pixels: Buffer) =
            when (pixels) {
                is ByteBuffer -> L2.glTexSubImage2D(target, level, x, y, w, h, format, type, pixels)
                is IntBuffer -> L2.glTexSubImage2D(target, level, x, y, w, h, format, type, pixels)
                is ShortBuffer -> L2.glTexSubImage2D(target, level, x, y, w, h, format, type, pixels)
                is FloatBuffer -> L2.glTexSubImage2D(target, level, x, y, w, h, format, type, pixels)
                else -> error("buffer type")
            }
        @JvmStatic fun glUniform1f(l: Int, x: Float) = L2.glUniform1f(l, x)
        @JvmStatic fun glUniform1i(l: Int, x: Int) = L2.glUniform1i(l, x)
        @JvmStatic fun glUniform2f(l: Int, x: Float, y: Float) = L2.glUniform2f(l, x, y)
        @JvmStatic fun glUniform3f(l: Int, x: Float, y: Float, z: Float) = L2.glUniform3f(l, x, y, z)
        @JvmStatic fun glUniform4f(l: Int, x: Float, y: Float, z: Float, w: Float) = L2.glUniform4f(l, x, y, z, w)
        @JvmStatic fun glUniform4fv(l: Int, count: Int, v: FloatArray, offset: Int) = L2.glUniform4fv(l, v.copyOfRange(offset, offset + count * 4))
        @JvmStatic fun glUniform2fv(l: Int, count: Int, v: FloatArray, offset: Int) = L2.glUniform2fv(l, v.copyOfRange(offset, offset + count * 2))
        @JvmStatic fun glUniform1fv(l: Int, count: Int, v: FloatArray, offset: Int) = L2.glUniform1fv(l, v.copyOfRange(offset, offset + count))
        @JvmStatic fun glUseProgram(p: Int) = L2.glUseProgram(p)
        @JvmStatic fun glVertexAttribPointer(i: Int, size: Int, type: Int, normalized: Boolean, stride: Int, ptr: Buffer) =
            when (ptr) {
                is FloatBuffer -> L2.glVertexAttribPointer(i, size, type, normalized, stride, ptr)
                is ByteBuffer -> L2.glVertexAttribPointer(i, size, type, normalized, stride, ptr)
                is ShortBuffer -> L2.glVertexAttribPointer(i, size, type, normalized, stride, ptr)
                is IntBuffer -> L2.glVertexAttribPointer(i, size, type, normalized, stride, ptr)
                else -> error("buffer type")
            }
        @JvmStatic fun glViewport(x: Int, y: Int, w: Int, h: Int) = L2.glViewport(x, y, w, h)
        @JvmStatic fun glFinish() = L2.glFinish()
        @JvmStatic fun glFlush() = L2.glFlush()
    }
}

open class GLES30 : GLES20() {
    companion object {
        const val GL_MAJOR_VERSION = 0x821B
        const val GL_MINOR_VERSION = 0x821C
        const val GL_RGBA8 = 0x8058
        const val GL_SRGB8_ALPHA8 = 0x8C43
        const val GL_RGBA16F = 0x881A
        const val GL_HALF_FLOAT = 0x140B
        const val GL_READ_FRAMEBUFFER = 0x8CA8
        const val GL_DRAW_FRAMEBUFFER = 0x8CA9
        @JvmStatic fun glBindVertexArray(a: Int) = L3.glBindVertexArray(a)
        @JvmStatic fun glBlitFramebuffer(sx0: Int, sy0: Int, sx1: Int, sy1: Int, dx0: Int, dy0: Int, dx1: Int, dy1: Int, mask: Int, filter: Int) =
            L3.glBlitFramebuffer(sx0, sy0, sx1, sy1, dx0, dy0, dx1, dy1, mask, filter)
    }
}
