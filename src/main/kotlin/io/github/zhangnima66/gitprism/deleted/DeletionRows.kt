package io.github.zhangnima66.gitprism.deleted

internal fun Deletion.commitAt(row: Int, previous: List<LineCommit>): LineCommit? = when (row) {
    0 -> commit
    in 1..lines.size -> previous.getOrNull(row - 1)
    else -> null
}

// The IDE groups revisions into age buckets. A removal may have no surviving line in that list.
internal fun colorIndex(commit: LineCommit, order: List<List<String>>, times: List<Long>, colors: Int): Int {
    if (order.isEmpty() || colors <= 1) return 0
    val exact = order.indexOfFirst { commit.hash in it }
    val rank = if (exact >= 0) exact else times.count { it > commit.time }.coerceAtMost(order.lastIndex)
    return rank * colors / order.size
}
