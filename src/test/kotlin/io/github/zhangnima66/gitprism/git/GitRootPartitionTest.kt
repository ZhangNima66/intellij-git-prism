package io.github.zhangnima66.gitprism.git

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

class GitRootPartitionTest {

    @Test
    fun `partitions primary linked and invalid roots`() {
        val primary = Path.of("/repo")
        val linked = Path.of("/linked")
        val invalid = Path.of("/broken")

        val result = partitionGitRoots(
            listOf(
                GitRootClassification(primary, GitRootKind.PRIMARY),
                GitRootClassification(linked, GitRootKind.LINKED),
                GitRootClassification(invalid, null),
            ),
        )

        assertEquals(setOf(primary), result.primaryWorktreePaths)
        assertEquals(setOf(linked), result.linkedWorktreePaths)
        assertEquals(setOf(invalid), result.invalidRootPaths)
    }

    @Test
    fun `partition preserves first-seen order and removes duplicate roots`() {
        val first = Path.of("/first")
        val second = Path.of("/second")

        val result = partitionGitRoots(
            listOf(
                GitRootClassification(second, GitRootKind.LINKED),
                GitRootClassification(first, GitRootKind.LINKED),
                GitRootClassification(second, GitRootKind.LINKED),
            ),
        )

        assertEquals(listOf(second, first), result.linkedWorktreePaths.toList())
    }
}
