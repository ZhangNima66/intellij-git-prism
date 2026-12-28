package io.github.zhangnima66.gitprism.deleted

import io.github.zhangnima66.gitprism.blame.parseAuthorTime
import io.github.zhangnima66.gitprism.blame.parseBlame

internal const val PAGE_SIZE = 20
private const val CONTEXT = 5

internal data class LineCommit(val hash: String, val time: Long, val author: String, val subject: String)
internal data class Deletion(
    val commit: LineCommit,
    val oldStart: Int, // One-based line in the parent.
    val lines: List<String>,
    val before: List<String>,
    val after: List<String>,
)
internal data class DeletionPage(val deletions: List<Deletion>, val count: Int, val more: Boolean)
internal data class LocatedDeletion(val deletion: Deletion, val gap: Int?) // Lines before the gap in the editor.

internal fun historyArguments(head: String, path: String, skip: Int) = listOf(
    "--no-merges", "--no-renames", "--no-notes", "--no-show-signature", "--no-decorate",
    "--no-ext-diff", "--no-textconv", "--no-color", "--encoding=UTF-8",
    "--unified=$CONTEXT", "--output-indicator-context==", "--max-count=${PAGE_SIZE + 1}", "--skip=$skip",
    "--format=commit:%H %at %an%nsubject:%s", head, "--", ":(literal)$path",
)

internal fun previousArguments(deletion: Deletion, path: String) = listOf(
    "--incremental", "--encoding=UTF-8", "-L", "${deletion.oldStart},+${deletion.lines.size}",
    "${deletion.commit.hash}^", "--", path,
)

internal fun detailsArguments(commit: LineCommit) = listOf(
    "--no-patch", "--no-notes", "--no-color", "--no-show-signature", "--encoding=UTF-8",
    "--format=%ae%n%B", commit.hash, "--",
)

private val blameHeader = Regex("""([0-9a-f]{40}|[0-9a-f]{64}) \d+ (\d+) (\d+)""")

// Incremental blame omits the source text. Ranges arrive out of order and only the first
// range for each hash carries metadata. The third field is the line in the parent snapshot.
internal fun parsePrevious(rows: List<String>, deletion: Deletion): List<LineCommit> {
    val authors = MutableList<LineCommit?>(deletion.lines.size) { null }
    val commits = mutableMapOf<String, LineCommit>()
    var i = 0
    while (i < rows.size) {
        val start = i
        val (hash, line, count) = requireNotNull(blameHeader.matchEntire(rows[i++])).destructured
        val from = line.toInt() - deletion.oldStart
        val length = count.toInt()
        require(from in authors.indices && length in 1..(authors.size - from))
        while (i < rows.size && !rows[i].startsWith("filename ")) i++
        require(i < rows.size)
        val commit = commits.getOrPut(hash) {
            val blame = requireNotNull(parseBlame(rows.subList(start, i)))
            LineCommit(hash, requireNotNull(blame.time), blame.author, blame.subject)
        }
        for (index in from until from + length) {
            require(authors[index] == null)
            authors[index] = commit
        }
        i++
    }
    return authors.requireNoNulls()
}

private val revision = Regex("""commit:([0-9a-f]{40}|[0-9a-f]{64}) (\d+) (.*)""")
private val hunk = Regex("""^@@ -(\d+)(?:,(\d+))? \+\d+(?:,(\d+))? @@""")

// Only consume prefixed lines inside a hunk. Removed source can itself look like a patch header.
internal fun parsePage(rows: List<String>): DeletionPage {
    val result = mutableListOf<Deletion>()
    var commit: LineCommit? = null
    var count = 0
    var i = 0
    while (i < rows.size) {
        val line = rows[i++]
        when {
            line.startsWith("commit:") -> {
                if (count == PAGE_SIZE) return DeletionPage(result, count, true)
                val (hash, seconds, author) = requireNotNull(revision.matchEntire(line)).destructured
                val subject = requireNotNull(rows.getOrNull(i++))
                require(subject.startsWith("subject:"))
                commit = LineCommit(hash, requireNotNull(parseAuthorTime(seconds)), author, subject.removePrefix("subject:"))
                count++
            }
            // Never mix in an older, unrelated file that previously occupied this path.
            line.startsWith("new file mode ") -> break
            line.startsWith("@@ ") -> {
                val (oldStart, oldSize, newSize) = requireNotNull(hunk.find(line)).destructured
                val body = mutableListOf<String>()
                var old = oldSize.ifEmpty { "1" }.toInt()
                var new = newSize.ifEmpty { "1" }.toInt()
                while (old > 0 || new > 0) {
                    require(i < rows.size)
                    val row = rows[i++]
                    when (row.firstOrNull()) {
                        '\\' -> continue // No newline at end of file
                        '-' -> old--
                        '+' -> new--
                        '=', ' ' -> { old--; new-- }
                        else -> throw IllegalArgumentException("Invalid Git patch line")
                    }
                    require(old >= 0 && new >= 0)
                    body.add(row)
                }
                collectDeletions(requireNotNull(commit), oldStart.toInt(), body, result)
            }
        }
    }
    return DeletionPage(result, count, false)
}

private fun collectDeletions(commit: LineCommit, start: Int, body: List<String>, result: MutableList<Deletion>) {
    val post = body.filterNot { it.startsWith('-') }.map { it.drop(1) }
    var oldLine = start
    var gap = 0
    var i = 0
    while (i < body.size) {
        if (body[i][0] != '-' && body[i][0] != '+') {
            i++
            gap++
            oldLine++
            continue
        }
        val first = oldLine
        val position = gap
        val removed = mutableListOf<String>()
        while (i < body.size && body[i][0] in "+-") {
            val row = body[i++]
            if (row[0] == '+') gap++ else {
                removed.add(row.drop(1))
                oldLine++
            }
        }
        // Any adjacent addition makes the entire change a replacement, not a pure deletion.
        if (position != gap) continue
        val before = post.subList((gap - CONTEXT).coerceAtLeast(0), gap).toList()
        val after = post.subList(gap, (gap + CONTEXT).coerceAtMost(post.size)).toList()
        // Preserve exact parent line numbers if an import and a declaration disappeared together.
        var from = 0
        for (end in 0..removed.size) {
            if (end < removed.size && !removed[end].trimStart().startsWith("import ")) continue
            while (from < end && removed[from].isBlank()) from++
            var to = end
            while (to > from && removed[to - 1].isBlank()) to--
            if (to > from) result.add(Deletion(commit, first + from, removed.subList(from, to).toList(), before, after))
            from = end + 1
        }
    }
}
