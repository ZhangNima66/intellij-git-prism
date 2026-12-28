package io.github.zhangnima66.gitprism.git

import io.github.zhangnima66.gitprism.util.normalized
import java.nio.file.Path

data class WorktreeInfo(
    val path: Path,
    val prunable: Boolean = false,
)

internal object GitWorktreeListParser {
    fun parse(output: String): List<WorktreeInfo> =
        runCatching {
            if ('\u0000' in output) parseNullTerminated(output) else parseBlockFormat(output)
        }.getOrDefault(emptyList())

    private fun parseNullTerminated(output: String): List<WorktreeInfo> {
        if (!output.endsWith("\u0000\u0000")) {
            throw IllegalArgumentException("NUL worktree output is missing a record delimiter")
        }

        val records = mutableListOf<WorktreeInfo>()
        var path: Path? = null
        var prunable = false

        for (field in output.split('\u0000')) {
            when {
                field.isEmpty() -> {
                    path?.let { records += WorktreeInfo(it, prunable) }
                    path = null
                    prunable = false
                }
                field.startsWith("worktree ") -> {
                    if (path != null) {
                        throw IllegalArgumentException(
                            "NUL worktree output is missing a record delimiter before the next worktree",
                        )
                    }
                    val text = field.removePrefix("worktree ")
                    if (text.isBlank()) {
                        throw IllegalArgumentException("NUL worktree output contains an empty worktree path")
                    }
                    path = Path.of(text).normalized()
                }
                field.startsWith("prunable") -> prunable = true
            }
        }

        if (records.isEmpty()) {
            throw IllegalArgumentException("NUL worktree output contains no worktree records")
        }
        return records
    }

    private fun parseBlockFormat(output: String): List<WorktreeInfo> {
        val records = output.split(Regex("\\r?\\n\\s*\\r?\\n"))
            .filter { it.isNotBlank() }
            .map { block ->
                val lines = block.lineSequence().filter { it.isNotBlank() }.toList()
                val worktreeLine = lines.firstOrNull { it.startsWith("worktree ") }
                    ?: error("Missing worktree field in block: $block")
                WorktreeInfo(
                    path = Path.of(worktreeLine.removePrefix("worktree ")).normalized(),
                    prunable = lines.any { it.startsWith("prunable") },
                )
            }
        require(records.isNotEmpty()) { "Worktree list output is empty" }
        return records
    }
}
