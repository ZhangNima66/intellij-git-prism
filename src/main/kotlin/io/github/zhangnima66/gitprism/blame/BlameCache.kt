package io.github.zhangnima66.gitprism.blame

// Owned by the active editor on the EDT. Keep metadata only, never document snapshots.
internal class BlameCache(private val path: String, private val stamp: Long, private val head: String) {
    private val lines = object : LinkedHashMap<Int, BlameLine>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, BlameLine>) = size > 100
    }

    fun matches(path: String, stamp: Long, head: String) =
        this.path == path && this.stamp == stamp && this.head == head

    operator fun get(line: Int): BlameLine? = lines[line]

    operator fun set(line: Int, blame: BlameLine) {
        lines[line] = blame
    }
}
