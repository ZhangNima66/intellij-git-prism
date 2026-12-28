package io.github.zhangnima66.gitprism.vcs

import io.github.zhangnima66.gitprism.git.GitLinkedWorktreeValidator
import java.nio.file.Files
import java.nio.file.Path

/** Returns whether the path is a Git repository without accepting stale linked metadata. */
internal fun Path.isValidGitRepository(): Boolean {
    val gitEntry = resolve(".git")
    val attrs = runCatching {
        Files.readAttributes(gitEntry, java.nio.file.attribute.BasicFileAttributes::class.java)
    }.getOrNull() ?: return false
    if (attrs.isDirectory) return true
    if (!attrs.isRegularFile) return false

    val gitDir = GitLinkedWorktreeValidator.discoverGitDir(this) ?: return false
    if (!Files.isDirectory(gitDir)) return false

    return if (GitLinkedWorktreeValidator.isWorktreeGitDirTarget(gitDir)) {
        GitLinkedWorktreeValidator.isValid(this)
    } else {
        true
    }
}
