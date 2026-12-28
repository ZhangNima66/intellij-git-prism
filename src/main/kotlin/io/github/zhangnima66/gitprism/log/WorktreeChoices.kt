package io.github.zhangnima66.gitprism.log

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.NaturalComparator
import com.intellij.openapi.vfs.VirtualFile
import git4idea.repo.GitRepositoryManager
import io.github.zhangnima66.gitprism.git.GitLinkedWorktreeValidator
import io.github.zhangnima66.gitprism.git.GitRootClassification
import io.github.zhangnima66.gitprism.git.GitRootKind
import java.nio.file.Path

/** Only roots sharing Git metadata belong in this selector. Paths, never labels, identify a root. */
internal fun worktreeChoices(roots: List<GitRootClassification>): Map<Path, String> {
    val groups = roots.filter { it.commonDir != null && it.kind != null }
        .distinctBy { it.path }
        .groupBy { it.commonDir }
        .values.filter { group -> group.size > 1 && group.any { it.kind == GitRootKind.LINKED } }

    val choices = mutableListOf<Choice>()
    for (group in groups) {
        val main = group.firstOrNull { it.kind == GitRootKind.PRIMARY }?.path
        val projectName = (main ?: group.first().commonDir?.parent)?.fileName
        if (main != null) choices += Choice(main, main, primary = true)
        for (root in group.filter { it.kind == GitRootKind.LINKED }.sortedBy { it.path }) {
            val path = root.path
            val alias = if (path.fileName == projectName && path.nameCount > 1) path.parent else path
            choices += Choice(path, alias)
        }
    }

    // Expand only ambiguous labels. A plain name stays put when a shortened name conflicts with it.
    val options = choices.associateWith { it.names(groups.size == 1) }
    val positions = choices.associateWith { 0 }.toMutableMap()
    fun name(choice: Choice) = options.getValue(choice)[positions.getValue(choice)]
    while (true) {
        val duplicate = choices.groupBy(::name).values.filter { it.size > 1 }
        if (duplicate.isEmpty()) break
        for (group in duplicate) {
            val available = group.filter { positions.getValue(it) < options.getValue(it).lastIndex }
            val shortened = available.filter { positions.getValue(it) < it.shortNames.size }
            for (choice in shortened.ifEmpty { available }) positions[choice] = positions.getValue(choice) + 1
        }
    }
    return choices.sortedWith(compareByDescending<Choice> { it.primary }
        .thenComparator { a, b -> NaturalComparator.INSTANCE.compare(name(a), name(b)) }
        .thenBy { it.path }).associate { it.path to name(it) }
}

private val datedName = Regex("""[A-Za-z]+-([0-9]{8})-(.+)""")

private data class Choice(val path: Path, val alias: Path, val primary: Boolean = false) {
    val shortNames = if (primary || alias != path) emptyList() else {
        datedName.matchEntire(alias.fileName.toString())?.destructured?.let { (date, title) ->
            if (title.isBlank()) emptyList() else listOf(title, "$date-$title")
        }.orEmpty()
    }

    fun names(singleRepo: Boolean): List<String> {
        if (primary && singleRepo) return listOf("main")
        return buildList {
            addAll(shortNames)
            for (start in alias.nameCount - 1 downTo 0) {
                val suffix = alias.subpath(start, alias.nameCount)
                add(if (primary) "$suffix · main" else suffix.toString())
            }
            add(path.toString()) // Final fallback is unique because roots are deduplicated by path.
        }
    }
}

internal data class WorktreeStyle(val name: String, val slot: Int)

// Native palette index 1 is reserved for primary roots. Prefer a stable slot per path.
internal fun worktreeStyles(roots: List<GitRootClassification>): Map<Path, WorktreeStyle> {
    val primary = roots.filter { it.kind == GitRootKind.PRIMARY }.mapTo(hashSetOf()) { it.path }
    val slots = listOf(0, 2, 3, 4, 5, 6, 7, 9, 10, 11, 12, 13)
    val used = mutableSetOf<Int>()
    return worktreeChoices(roots).mapValues { (path, name) ->
        if (path in primary) return@mapValues WorktreeStyle(name, 1)
        val start = Math.floorMod(path.toString().hashCode(), slots.size)
        val index = slots.indices.firstOrNull { slots[(start + it) % slots.size] !in used } ?: 0
        val slot = slots[(start + index) % slots.size]
        used += slot
        WorktreeStyle(name, slot)
    }
}

// Reorder participating entries only, leaving other repositories at their native positions.
internal fun <T, R> orderWorktrees(items: MutableList<T>, styles: Map<R, WorktreeStyle>, path: (T) -> R) {
    val positions = styles.keys.withIndex().associate { it.value to it.index }
    val indices = items.indices.filter { path(items[it]) in positions }
    val sorted = indices.map { items[it] }.sortedBy { positions[path(it)] }
    indices.forEachIndexed { i, index -> if (items[index] !== sorted[i]) items[index] = sorted[i] }
}

internal fun branchLabel(branch: String?, revision: String?): String =
    branch ?: revision?.let { "Detached HEAD · ${it.take(8)}" } ?: "无提交"

// Git4Idea has already resolved each root's .git pointer and commondir. Only read its
// in-memory snapshot here. Never run Git or touch the filesystem during a toolbar update.
internal fun worktreeStyles(project: Project, candidates: Collection<VirtualFile>): Map<VirtualFile, WorktreeStyle> {
    val manager = GitRepositoryManager.getInstance(project)
    val roots = candidates.filter { it.isValid && it.isInLocalFileSystem }.associateBy { it.toNioPath() }
    val classifications = roots.mapNotNull { (path, root) ->
        val files = manager.getRepositoryForRootQuick(root)?.repositoryFiles ?: return@mapNotNull null
        val common = files.commonGitDir.toNioPath()
        val gitDir = files.worktreeGitDir.toNioPath()
        val kind = when {
            gitDir == common -> GitRootKind.PRIMARY
            gitDir.parent?.parent == common && GitLinkedWorktreeValidator.isWorktreeGitDirTarget(gitDir) ->
                GitRootKind.LINKED
            else -> return@mapNotNull null
        }
        GitRootClassification(path, kind, common)
    }
    return worktreeStyles(classifications).mapKeys { roots.getValue(it.key) }
}
