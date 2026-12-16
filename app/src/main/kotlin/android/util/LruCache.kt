package android.util

open class LruCache<K : Any, V : Any>(private val maxSize: Int) {
    private val map = LinkedHashMap<K, V>(16, 0.75f, true)
    private var size = 0
    protected open fun sizeOf(key: K, value: V): Int = 1
    @Synchronized fun get(key: K): V? = map[key]
    @Synchronized fun put(key: K, value: V): V? {
        val old = map.put(key, value)
        if (old != null) size -= sizeOf(key, old)
        size += sizeOf(key, value)
        while (size > maxSize && map.isNotEmpty()) {
            val e = map.entries.iterator().next()
            map.remove(e.key); size -= sizeOf(e.key, e.value)
        }
        return old
    }
    @Synchronized fun remove(key: K): V? = map.remove(key)?.also { size -= sizeOf(key, it) }
    @Synchronized fun evictAll() { map.clear(); size = 0 }
}
