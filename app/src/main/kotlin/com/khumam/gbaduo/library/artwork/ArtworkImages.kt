package com.khumam.gbaduo.library.artwork

import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.max

/** GBADuo for Linux: upstream's artwork shrinking for the cache, with ImageIO. */
object ArtworkImages {
    private const val MAX_SIDE = 640
    private const val MIN_SIDE = 64

    fun encode(bytes: ByteArray): ByteArray? {
        val decoded = runCatching { ImageIO.read(bytes.inputStream()) }.getOrNull() ?: return null
        if (decoded.width < MIN_SIDE || decoded.height < MIN_SIDE) return null
        val long = max(decoded.width, decoded.height)
        val alpha = decoded.colorModel.hasAlpha()
        val image = if (long > MAX_SIDE) {
            val scale = MAX_SIDE.toFloat() / long
            val w = (decoded.width * scale).toInt().coerceAtLeast(1)
            val h = (decoded.height * scale).toInt().coerceAtLeast(1)
            BufferedImage(w, h, if (alpha) BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB).also { out ->
                val g = out.createGraphics()
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                g.drawImage(decoded, 0, 0, w, h, null)
                g.dispose()
            }
        } else if (!alpha && decoded.type != BufferedImage.TYPE_INT_RGB) {
            BufferedImage(decoded.width, decoded.height, BufferedImage.TYPE_INT_RGB).also { out ->
                out.createGraphics().apply { drawImage(decoded, 0, 0, null); dispose() }
            }
        } else decoded
        val out = ByteArrayOutputStream()
        val ok = ImageIO.write(image, if (alpha) "png" else "jpg", out)
        return if (ok) out.toByteArray() else null
    }

    fun decode(file: File, maxWidth: Int, maxHeight: Int): BufferedImage? = runCatching { ImageIO.read(file) }.getOrNull()
}
