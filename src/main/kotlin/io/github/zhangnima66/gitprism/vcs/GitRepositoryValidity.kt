package io.github.zhangnima66.gitprism.vcs

import io.github.zhangnima66.gitprism.git.GitLinkedWorktreeValidator
import java.nio.file.Files
import java.nio.file.Path

/** Validates a scan target. A failed check alone cannot authorize removal of a user mapping. */
internal fun Path.isValidGitRepository(): Boolean {
    val gitDir = GitLinkedWorktreeValidator.discoverGitDir(this)
        ?: return Files.isDirectory(resolve(".git"))

    return if (GitLinkedWorktreeValidator.isWorktreeGitDirTarget(gitDir)) {
        GitLinkedWorktreeValidator.isValid(this)
    } else {
        Files.isDirectory(gitDir)
    }
}
