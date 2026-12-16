package android.content.res

import java.io.FileNotFoundException
import java.io.InputStream

/** Upstream's assets/ folder, from the classpath. */
class AssetManager {
    fun open(path: String): InputStream =
        AssetManager::class.java.classLoader.getResourceAsStream(path.trimStart('/')) ?: throw FileNotFoundException(path)

    fun list(path: String): Array<String> = emptyArray()
}
