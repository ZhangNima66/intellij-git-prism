package io.github.zhangnima66.gitprism.git

import java.nio.file.Files
import java.nio.file.Path

enum class GitRootKind {
    PRIMARY,
    LINKED,
}

object GitWorktreeRootClassifier {
    fun classify(root: Path, commonDir: Path): GitRootKind? {
        return runCatching {
            if (!Files.isDirectory(root)) return null

            val gitEntry = root.resolve(".git")
            when {
                Files.isDirectory(gitEntry) -> GitRootKind.PRIMARY
                GitLinkedWorktreeValidator.isLinkedWorktree(root, commonDir) -> GitRootKind.LINKED
                Files.isRegularFile(gitEntry) &&
                    GitLinkedWorktreeValidator.discoverGitDir(root)?.let { Files.isDirectory(it) } == true &&
                    !GitLinkedWorktreeValidator.isWorktreeGitDir(root) -> GitRootKind.PRIMARY
                else -> null
            }
        }.getOrNull()
    }
}
