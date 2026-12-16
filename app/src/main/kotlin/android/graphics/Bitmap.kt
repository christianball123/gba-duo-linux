package android.graphics

import java.awt.image.BufferedImage
import java.io.File
import java.nio.ByteBuffer
import javax.imageio.ImageIO

/** GBADuo for Linux: the few Bitmap calls upstream's non-UI code makes (the slang shader chain's lookup images). */
class Bitmap private constructor(private val argb: IntArray, val width: Int, val height: Int) {
    enum class Config { ARGB_8888, RGB_565, ALPHA_8, RGBA_F16, HARDWARE }
    val config: Config get() = Config.ARGB_8888
    fun copy(config: Config, mutable: Boolean): Bitmap = Bitmap(argb.copyOf(), width, height)
    fun recycle() {}
    fun getPixels(out: IntArray, offset: Int, stride: Int, x: Int, y: Int, w: Int, h: Int) {
        for (row in 0 until h) System.arraycopy(argb, (y + row) * width + x, out, offset + row * stride, w)
    }
    /** Non-premultiplied RGBA bytes, as Android's copyPixelsToBuffer gives for a bitmap decoded with inPremultiplied = false. */
    fun copyPixelsToBuffer(dst: ByteBuffer) {
        for (p in argb) {
            dst.put((p shr 16).toByte()); dst.put((p shr 8).toByte()); dst.put(p.toByte()); dst.put((p ushr 24).toByte())
        }
    }

    companion object {
        @JvmStatic fun createBitmap(colors: IntArray, offset: Int, stride: Int, width: Int, height: Int, config: Config): Bitmap {
            val px = IntArray(width * height)
            for (row in 0 until height) System.arraycopy(colors, offset + row * stride, px, row * width, width)
            return Bitmap(px, width, height)
        }
        internal fun from(image: BufferedImage): Bitmap {
            val px = IntArray(image.width * image.height)
            image.getRGB(0, 0, image.width, image.height, px, 0, image.width)
            return Bitmap(px, image.width, image.height)
        }
    }
}

object BitmapFactory {
    class Options {
        @JvmField var inPremultiplied = true
        @JvmField var inJustDecodeBounds = false
        @JvmField var outWidth = 0
        @JvmField var outHeight = 0
    }
    @JvmStatic fun decodeFile(path: String, options: Options? = null): Bitmap? =
        runCatching { ImageIO.read(File(path))?.let { Bitmap.from(it) } }.getOrNull()
    @JvmStatic fun decodeStream(input: java.io.InputStream?): Bitmap? =
        runCatching { input?.let { ImageIO.read(it) }?.let { Bitmap.from(it) } }.getOrNull()
    @JvmStatic fun decodeByteArray(data: ByteArray, offset: Int, length: Int): Bitmap? =
        runCatching { ImageIO.read(data.inputStream(offset, length))?.let { Bitmap.from(it) } }.getOrNull()
}
