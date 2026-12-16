package com.khumam.gbaduo.linux

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer

/**
 * A Compose UI drawn off screen (Skia, on the CPU) at [width] x [height] pixels, for a GL texture ([draw]) or a pixel
 * buffer ([renderInto], the bottom screen). Runs on [MainThread].
 */
@OptIn(ExperimentalComposeUiApi::class)
class ComposeLayer(width: Int, height: Int, density: Float, private val content: @Composable () -> Unit) {
    var width = width
        private set
    var height = height
        private set
    private var density = density
    private var scene = ImageComposeScene(width, height, Density(density), MainDispatcher, content)
    private var bitmap = Bitmap()
    private var texture = 0
    private var textureW = 0
    private var textureH = 0
    private var dirty = true
    private var pixels: ByteBuffer? = null
    private val start = System.nanoTime()

    fun resize(w: Int, h: Int, density: Float) {
        if (w == width && h == height && this.density == density) return
        width = w; height = h; this.density = density
        scene.close()
        scene = ImageComposeScene(w, h, Density(density), MainDispatcher, content)
        dirty = true
    }

    /** Something changed since the last render (state, animation, input). */
    val needsRender: Boolean get() = dirty || scene.hasInvalidations()

    private fun render(): Boolean {
        if (!needsRender) return false
        dirty = false
        val image = scene.render(System.nanoTime() - start)
        val info = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
        if (bitmap.width != width || bitmap.height != height) {
            bitmap.close()
            bitmap = Bitmap().apply { allocPixels(info) }
        }
        image.readPixels(bitmap, 0, 0)
        image.close()
        return true
    }

    private fun pixelBuffer(): ByteBuffer {
        val addr = bitmap.peekPixels()!!.addr
        return MemoryUtil.memByteBuffer(addr, width * height * 4)
    }

    /** Draws the layer over the window (GL context current), rendering first if it changed. */
    fun draw(x: Float, y: Float, w: Float, h: Float, winW: Int, winH: Int, alpha: Float = 1f) {
        if (texture == 0) texture = GlQuad.newTexture()
        if (render() || textureW != width || textureH != height) {
            GlQuad.upload(texture, width, height, pixelBuffer(), textureW == width && textureH == height)
            textureW = width; textureH = height
        }
        GlQuad.draw(texture, x, y, w, h, winW, winH, alpha)
    }

    /** Renders if needed and copies RGBA pixels into [out] (width * height * 4 bytes); false when nothing changed. */
    fun renderInto(out: ByteBuffer, force: Boolean = false): Boolean {
        if (!render() && !force) return false
        MemoryUtil.memCopy(MemoryUtil.memAddress(pixelBuffer()), MemoryUtil.memAddress(out), (width * height * 4).toLong())
        return true
    }

    fun invalidate() { dirty = true }

    private var pointerDown = false

    /** A finger or the mouse at [x], [y] in layer pixels. */
    fun pointer(type: PointerEventType, x: Float, y: Float, touch: Boolean) {
        val pressed = when (type) {
            PointerEventType.Press -> true
            PointerEventType.Release -> false
            else -> pointerDown
        }
        pointerDown = pressed
        scene.sendPointerEvent(
            eventType = type,
            position = Offset(x, y),
            type = if (touch) PointerType.Touch else PointerType.Mouse,
            buttons = PointerButtons(isPrimaryPressed = pressed),
        )
        dirty = true
    }

    fun scroll(x: Float, y: Float, dy: Float) {
        scene.sendPointerEvent(PointerEventType.Scroll, Offset(x, y), scrollDelta = Offset(0f, dy), type = PointerType.Mouse)
    }

    fun sendKey(event: androidx.compose.ui.input.key.KeyEvent): Boolean = scene.sendKeyEvent(event).also { dirty = true }

    fun close() {
        scene.close()
        bitmap.close()
        if (texture != 0) org.lwjgl.opengles.GLES20.glDeleteTextures(texture)
        texture = 0
    }
}
