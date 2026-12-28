package com.incxy.xiaoji

import android.content.Context

/**
 * 纯内存向量索引：记录从飞书拉下来后，在后台算一次向量；进程退出即丢弃，
 * 不落任何本地数据库。记录量不大时暴力检索足够快。
 */
class VectorIndex(context: Context) {

    private data class Entry(val key: Long, val vec: FloatArray)

    private val lock = Any()
    private val entries = ArrayList<Entry>()
    private val keys = HashSet<Long>()

    @Volatile
    var ready = false
        private set

    fun open() {
        synchronized(lock) {
            entries.clear()
            keys.clear()
            ready = true
        }
    }

    fun size(): Int = synchronized(lock) { entries.size }

    fun has(key: Long): Boolean = synchronized(lock) { keys.contains(key) }

    fun put(key: Long, vec: FloatArray) {
        synchronized(lock) {
            val index = entries.indexOfFirst { it.key == key }
            if (index >= 0) entries[index] = Entry(key, vec) else entries.add(Entry(key, vec))
            keys.add(key)
        }
    }

    fun search(query: FloatArray, topK: Int = 6, minScore: Float = 0.32f): List<Pair<Long, Float>> {
        synchronized(lock) {
            if (entries.isEmpty()) return emptyList()
            val scored = ArrayList<Pair<Long, Float>>(entries.size)
            for (entry in entries) {
                val score = dot(query, entry.vec)
                if (score >= minScore) scored.add(entry.key to score)
            }
            scored.sortByDescending { it.second }
            return scored.take(topK)
        }
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        val n = minOf(a.size, b.size)
        var sum = 0f
        for (i in 0 until n) sum += a[i] * b[i]
        return sum
    }

    fun close() {
        synchronized(lock) {
            entries.clear()
            keys.clear()
            ready = false
        }
    }
}
