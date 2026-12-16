package com.khumam.gbaduo.linux

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Pixmap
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
    private var texture = 0
    private var textureW = 0
    private var textureH = 0
    private var dirty = true
    private var pixels: ByteBuffer? = null
    private var pixmap: Pixmap? = null
    private var pixmapW = 0
    private var pixmapH = 0
    private val start = System.nanoTime()

    fun resize(w: Int, h: Int, density: Float) {
        if (w == width && h == height && this.density == density) return
        width = w; height = h; this.density = density
        scene.close()
        scene = ImageComposeScene(w, h, Density(density), MainDispatcher, content)
        dirty = true
    }

    /** Something changed since the last render (state, animation, input). */
    /** State written outside a composition reaches the scenes only once apply notifications go out: send them first. */
    val needsRender: Boolean get() {
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        return dirty || pumpFrames > 0 || scene.hasInvalidations()
    }

    /**
     * Renders the next few frames whatever [needsRender] says. A scene recomposes on its own frame clock, which only ticks
     * when it renders: after a change made from outside (a key, a dialog opening) a scene rendered just before its
     * recomposition ran can otherwise wait with a stale picture.
     */
    fun pump(frames: Int = 3) { pumpFrames = maxOf(pumpFrames, frames) }
    private var pumpFrames = 0

    private fun render(): Boolean {
        if (!needsRender) return false
        dirty = false
        if (pumpFrames > 0) pumpFrames--
        val image = scene.render(System.nanoTime() - start)
        val bytes = width * height * 4
        if (pixels == null || pixmapW != width || pixmapH != height) {
            pixmap?.close()
            pixels?.let(MemoryUtil::memFree)
            val buf = MemoryUtil.memAlloc(bytes)
            pixels = buf
            pixmap = Pixmap.make(ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL), MemoryUtil.memAddress(buf), width * 4)
            pixmapW = width; pixmapH = height
        }
        // Into memory this class owns: a pointer into a Skia Bitmap's pixels can go stale under memory pressure.
        val ok = image.readPixels(pixmap!!, 0, 0, false)
        image.close()
        return true
    }

    private fun pixelBuffer(): ByteBuffer = pixels!!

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

    /**
     * Marks the layer dirty after a state change made outside the scene. The
     * apply notification is sent at once: when several scenes share the main
     * thread, a write left pending until the next render can be missed by this
     * scene's recomposer, which then renders stale (empty) content.
     */
    fun invalidate() {
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        dirty = true
        pump()
    }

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
        pixmap?.close(); pixmap = null
        pixels?.let(MemoryUtil::memFree); pixels = null
        if (texture != 0) org.lwjgl.opengles.GLES20.glDeleteTextures(texture)
        texture = 0
    }
}
