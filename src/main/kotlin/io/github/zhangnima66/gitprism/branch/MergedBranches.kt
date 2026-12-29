package io.github.zhangnima66.gitprism.branch

import git4idea.validators.GitRefNameValidator
import io.github.zhangnima66.gitprism.util.realOrNormalized
import java.nio.file.Path

internal data class MergeTarget(val branch: String = "master", val preferRemote: Boolean = true) {
    fun isValid(): Boolean = branch != "HEAD" && branch != "@" &&
        !branch.startsWith("refs/") && !branch.startsWith("origin/") && ".lock/" !in branch &&
        GitRefNameValidator.getInstance().checkInput(branch)

    fun resolve(hasRemote: (String) -> Boolean, hasLocal: (String) -> Boolean): String? = when {
        preferRemote && hasRemote("origin/$branch") -> "refs/remotes/origin/$branch"
        hasLocal(branch) -> "refs/heads/$branch"
        else -> null
    }
}

internal data class MergedBranches(val base: String, val names: Set<String>)

// Git and IDEA can refer to the same .git directory via different symlinks on macOS.
internal fun <T> groupWorktreesByCommonDir(dirs: Map<T, Path>): Collection<List<T>> {
    if (dirs.size <= 1) return dirs.keys.map { listOf(it) }
    return dirs.entries.groupBy({ it.value.realOrNormalized() }, { it.key }).values
}

internal fun mergedArguments(base: String) = listOf("--merged=$base", "--format=%(refname)", "refs/heads/")

internal fun mergedLocalNames(output: List<String>, baseBranch: String): Set<String> = output.asSequence()
    .filter { it.startsWith("refs/heads/") }
    .map { it.removePrefix("refs/heads/") }
    .filter { it.isNotEmpty() && it != baseBranch }
    .toSet()

// A single row may represent several repositories. Never label a partial match.
internal fun mergeHint(byRoot: Map<String, MergedBranches>, roots: List<String>, name: String): String? {
    if (roots.isEmpty()) return null
    val bases = linkedSetOf<String>()
    for (root in roots) {
        val merged = byRoot[root] ?: return null
        if (name !in merged.names) return null
        bases.add(merged.base)
    }
    return "已合并到 " + bases.joinToString("、")
}
