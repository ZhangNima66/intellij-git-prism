package io.github.zhangnima66.gitprism.git

import io.github.zhangnima66.gitprism.util.normalized
import io.github.zhangnima66.gitprism.util.realOrNormalized
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/** Validates the on-disk, bidirectional association for a linked worktree. */
object GitLinkedWorktreeValidator {
    fun isLinkedWorktree(worktree: Path, commonDir: Path): Boolean =
        runCatching { isValidInternal(worktree, commonDir) }.getOrDefault(false)

    fun isValid(worktree: Path): Boolean =
        runCatching {
            discoverCommonDir(worktree)?.let { isValidInternal(worktree, it) } == true
        }.getOrDefault(false)

    fun discoverCommonDir(worktree: Path): Path? {
        val linkedGitDir = discoverGitDir(worktree) ?: return null
        if (!Files.isDirectory(linkedGitDir)) return null
        return readMetadataPath(linkedGitDir.resolve("commondir"), linkedGitDir)
            ?.realOrNormalized()
    }

    /** Resolves a gitfile target without asserting that it is a linked worktree. */
    fun discoverGitDir(worktree: Path): Path? {
        val gitEntry = worktree.resolve(".git")
        if (!Files.isRegularFile(gitEntry)) return null
        return readGitFile(gitEntry, worktree)
    }

    /**
     * A gitfile target below a repository's `<commonDir>/worktrees` directory is a linked-worktree
     * candidate even when its metadata is already stale. This lets reconciliation remove a
     * broken linked mapping without treating submodule gitdirs under `.git/modules` as linked.
     */
    fun isWorktreeGitDir(worktree: Path): Boolean =
        discoverGitDir(worktree)?.let(::isWorktreeGitDirTarget) == true

    fun isWorktreeGitDirTarget(gitDir: Path): Boolean {
        val worktreesDir = gitDir.parent ?: return false
        val commonDir = worktreesDir.parent ?: return false
        if (worktreesDir.fileName?.toString() != "worktrees") return false

        // A submodule gitdir lives below <super-common-dir>/.git/modules. Its own nested
        // worktrees directory must remain a primary/submodule mapping, not a top-level linked
        // worktree owned by this plugin.
        var afterDotGit = false
        for (part in commonDir) {
            val name = part.toString()
            if (afterDotGit && name == "modules") return false
            if (name == ".git") afterDotGit = true
        }
        return true
    }

    fun isValid(worktree: Path, commonDir: Path): Boolean {
        return runCatching { isValidInternal(worktree, commonDir) }.getOrDefault(false)
    }

    private fun isValidInternal(worktree: Path, commonDir: Path): Boolean {
        if (!Files.isDirectory(worktree)) return false

        val realCommonDir = commonDir.realOrNormalized()
        if (!Files.isDirectory(realCommonDir)) return false

        val realWorktreesDir = realCommonDir.resolve("worktrees").realOrNormalized()
        if (!Files.isDirectory(realWorktreesDir)) return false

        val gitEntry = worktree.resolve(".git")
        if (!Files.isRegularFile(gitEntry)) return false

        val linkedGitDir = discoverGitDir(worktree) ?: return false
        if (!Files.isDirectory(linkedGitDir)) return false

        val realGitDir = linkedGitDir.realOrNormalized()
        if (realGitDir == realWorktreesDir || !realGitDir.startsWith(realWorktreesDir)) return false

        val recordedCommonDir = readMetadataPath(linkedGitDir.resolve("commondir"), linkedGitDir)
            ?: return false
        if (recordedCommonDir.realOrNormalized() != realCommonDir) return false

        val recordedGitEntry = readMetadataPath(linkedGitDir.resolve("gitdir"), linkedGitDir)
            ?: return false
        return recordedGitEntry.realOrNormalized() == gitEntry.realOrNormalized()
    }

    private fun readGitFile(file: Path, base: Path): Path? =
        readMetadataPath(file, base, prefix = "gitdir:")

    private fun readMetadataPath(file: Path, base: Path, prefix: String? = null): Path? {
        val content = try {
            Files.readString(file, StandardCharsets.UTF_8).trim()
        } catch (_: Exception) {
            return null
        }
        val value = if (prefix == null) {
            content
        } else {
            if (!content.startsWith(prefix)) return null
            content.removePrefix(prefix).trim()
        }
        if (value.isEmpty()) return null

        return try {
            val path = Path.of(value)
            if (path.isAbsolute) path.normalized() else base.resolve(path).normalized()
        } catch (_: Exception) {
            null
        }
    }
}
