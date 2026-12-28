package io.github.zhangnima66.gitprism.deleted

// Compare with the current document (including unsaved edits), not the old patch line numbers.
internal fun locate(deletions: List<Deletion>, text: String): List<LocatedDeletion> {
    if (deletions.isEmpty()) return emptyList()
    val lines = if (text.isEmpty()) emptyList() else text.removeSuffix("\n").lines().map { it.trim() }
    val index = lines.indices.filter { lines[it].any(Char::isLetterOrDigit) }.groupBy { lines[it] }

    fun find(deletion: Deletion): Int? {
        val left = deletion.before.asReversed().map { it.trim() }
        val right = deletion.after.map { it.trim() }
        // Each unchanged neighbour votes for the gap at its original relative distance.
        // A brace or empty line can corroborate a match but cannot identify a location.
        val candidates = mutableSetOf<Int>()
        left.forEachIndexed { i, s -> index[s]?.forEach { candidates.add(it + i + 1) } }
        right.forEachIndexed { i, s -> index[s]?.forEach { candidates.add(it - i) } }

        fun score(context: List<String>, first: Int, step: Int): Int {
            if (context.isEmpty()) return if (first !in lines.indices) 0 else -1
            var matches = 0
            var exact = true
            for ((i, expected) in context.withIndex()) {
                if (lines.getOrNull(first + i * step) != expected) exact = false
                else if (expected in index) matches++
            }
            return if (matches > 0 || exact) matches else -1
        }

        var best = 0
        var result: Int? = null
        for (gap in candidates) {
            if (gap !in 0..lines.size) continue
            val a = score(left, gap - 1, -1)
            val b = score(right, gap, 1)
            if (a < 0 || b < 0) continue
            if (left.firstOrNull() != lines.getOrNull(gap - 1) && right.firstOrNull() != lines.getOrNull(gap)) continue
            if (a + b > best) {
                best = a + b
                result = gap
            } else if (a + b == best) result = null
        }
        val gap = result ?: return null
        // Repeated neighbours can still match after the removed lines have been restored.
        fun presentAt(start: Int) = start >= 0 && start + deletion.lines.size <= lines.size &&
            deletion.lines.indices.all { lines[start + it] == deletion.lines[it].trim() }
        return if (presentAt(gap) || presentAt(gap - deletion.lines.size)) null else gap
    }
    return deletions.map { LocatedDeletion(it, find(it)) }
}
