package io.github.zhangnima66.gitprism.branch

import io.github.zhangnima66.gitprism.util.realOrNormalized
import java.nio.file.Path

internal data class MergedBranches(val base: String, val names: Set<String>)

// Git and IDEA can refer to the same .git directory via different symlinks on macOS.
internal fun <T> groupWorktreesByCommonDir(dirs: Map<T, Path>): Collection<List<T>> {
    if (dirs.size <= 1) return dirs.keys.map { listOf(it) }
    return dirs.entries.groupBy({ it.value.realOrNormalized() }, { it.key }).values
}

internal fun mergeBase(hasRemote: Boolean, hasLocal: Boolean): String? = when {
    hasRemote -> "refs/remotes/origin/master"
    hasLocal -> "refs/heads/master"
    else -> null
}

internal fun mergedArguments(base: String) = listOf("--merged=$base", "--format=%(refname)", "refs/heads/")

internal fun mergedLocalNames(output: List<String>): Set<String> = output.asSequence()
    .filter { it.startsWith("refs/heads/") }
    .map { it.removePrefix("refs/heads/") }
    .filter { it.isNotEmpty() && it != "master" }
    .toSet()

// A single row may represent several repositories. Never label a partial match.
internal fun mergeHint(byRoot: Map<String, MergedBranches>, roots: List<String>, name: String): String? {
    if (name == "master" || roots.isEmpty()) return null
    val bases = linkedSetOf<String>()
    for (root in roots) {
        val merged = byRoot[root] ?: return null
        if (name !in merged.names) return null
        bases.add(merged.base)
    }
    return "已合并到 " + bases.joinToString("、")
}
