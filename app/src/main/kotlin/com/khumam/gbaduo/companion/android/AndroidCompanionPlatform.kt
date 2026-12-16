package com.khumam.gbaduo.companion.android

import android.util.Log
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import com.khumam.gbaduo.companion.LayoutParser
import com.khumam.gbaduo.companion.style.CssParser
import com.khumam.gbaduo.companion.style.FontFace
import com.khumam.gbaduo.companion.ui.CompanionPlatform
import com.khumam.gbaduo.emu.NativeCore
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.FilterBlurMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.MaskFilter
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * GBADuo for Linux: upstream's AndroidCompanionPlatform (same name, so CompanionController is unchanged) on Skia: pack fonts
 * and images (kept inside the pack), `gfx:` sprites from the pack's Lua, and blurred box shadows.
 */
class AndroidCompanionPlatform(private val packDir: File, private val fontFaces: List<FontFace>) : CompanionPlatform {

    private val families = HashMap<List<String>, FontFamily>()
    private val bitmaps = HashMap<File, ImageBitmap?>()
    private val sprites = object : LruCache<String, ImageBitmap>(SPRITE_CACHE_PIXELS) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height
    }

    override fun fontFamily(families: List<String>): FontFamily = this.families.getOrPut(families) {
        families.firstNotNullOfOrNull { family -> resolveFamily(family) } ?: FontFamily.Default
    }

    private fun resolveFamily(family: String): FontFamily? {
        if (family.startsWith(LayoutParser.ASSET_FONT_PREFIX)) {
            val file = packFile("assets/" + family.removePrefix(LayoutParser.ASSET_FONT_PREFIX)) ?: return null
            return runCatching { FontFamily(Font(file)) }.getOrNull()
        }
        val faces = fontFaces.filter { it.family.equals(family, ignoreCase = true) && it.file.isFile }
        if (faces.isNotEmpty()) {
            return runCatching {
                FontFamily(faces.map { Font(it.file, FontWeight(it.weight.coerceIn(1, 1000)), if (it.italic) FontStyle.Italic else FontStyle.Normal) })
            }.getOrNull()
        }
        return when (family.lowercase()) {
            "serif" -> FontFamily.Serif
            "sans-serif", "system-ui", "ui-sans-serif" -> FontFamily.SansSerif
            "monospace", "ui-monospace" -> FontFamily.Monospace
            "cursive" -> FontFamily.Cursive
            else -> null
        }
    }

    override fun cssImage(url: String, baseDir: File?): ImageBitmap? = packFile(url, baseDir)?.let { bitmap(it) }

    fun loadImage(key: String): ImageBitmap? = when {
        key.startsWith("asset:") -> packFile("assets/" + key.removePrefix("asset:"))?.let { bitmap(it) }
        key.startsWith("gfx:") -> sprite(key)
        else -> null
    }

    override fun setBlur(paint: Paint, radius: Float) {
        if (radius > 0f) paint.asFrameworkPaint().maskFilter = MaskFilter.makeBlur(FilterBlurMode.NORMAL, radius / 2f)
    }

    private fun packFile(relativePath: String, baseDir: File? = null): File? =
        CssParser.resolveUrl(relativePath, baseDir ?: packDir, packDir)?.takeIf { it.isFile }

    private fun bitmap(file: File): ImageBitmap? = bitmaps.getOrPut(file) {
        runCatching { Image.makeFromEncoded(file.readBytes()).toComposeImageBitmap() }
            .onFailure { Log.w(TAG, "Bad image $file", it) }.getOrNull()
    }

    private fun sprite(key: String): ImageBitmap? {
        sprites.get(key)?.let { return it }
        val data = NativeCore.nativeImage(key) ?: return null
        val width = data[0]
        val height = data[1]
        if (width <= 0 || height <= 0 || data.size < 2 + width * height) return null
        val image = argbImage(data, 2, width, height)
        sprites.put(key, image)
        return image
    }

    private companion object {
        const val TAG = "CompanionPlatform"
        const val SPRITE_CACHE_PIXELS = 4 * 1024 * 1024

        /** ARGB ints (unpremultiplied, as Android's Bitmap.createBitmap takes them) as an image. */
        fun argbImage(data: IntArray, offset: Int, width: Int, height: Int): ImageBitmap {
            val bytes = ByteBuffer.allocate(width * height * 4).order(ByteOrder.LITTLE_ENDIAN)
            bytes.asIntBuffer().put(data, offset, width * height)
            val bitmap = Bitmap()
            bitmap.allocPixels(ImageInfo.makeN32(width, height, ColorAlphaType.UNPREMUL))
            bitmap.installPixels(bytes.array())
            bitmap.setImmutable()
            return bitmap.asComposeImageBitmap()
        }
    }
}
