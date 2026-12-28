package io.github.zhangnima66.gitprism.git

import java.nio.file.Path

data class GitRootClassification(
    val path: Path,
    val kind: GitRootKind?,
    val commonDir: Path? = null,
)

data class GitRootPartition(
    val primaryWorktreePaths: Set<Path>,
    val linkedWorktreePaths: Set<Path>,
    val invalidRootPaths: Set<Path>,
)

fun partitionGitRoots(classifications: Collection<GitRootClassification>): GitRootPartition {
    val primary = linkedSetOf<Path>()
    val linked = linkedSetOf<Path>()
    val invalid = linkedSetOf<Path>()

    classifications.forEach { classification ->
        when (classification.kind) {
            GitRootKind.PRIMARY -> primary.add(classification.path)
            GitRootKind.LINKED -> linked.add(classification.path)
            null -> invalid.add(classification.path)
        }
    }

    return GitRootPartition(primary, linked, invalid)
}
