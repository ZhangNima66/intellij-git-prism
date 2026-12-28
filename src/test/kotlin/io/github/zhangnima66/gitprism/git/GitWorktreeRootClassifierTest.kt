package io.github.zhangnima66.gitprism.git

import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals

class GitWorktreeRootClassifierTest {

    @Test
    fun `classifies git directory as primary`() {
        val root = Files.createTempDirectory("root-classifier-primary")
        val commonDir = root.resolve(".git").also { it.createDirectories() }

        assertEquals(GitRootKind.PRIMARY, GitWorktreeRootClassifier.classify(root, commonDir))

        root.toFile().deleteRecursively()
    }

    @Test
    fun `classifies valid linked worktree as linked`() {
        val fixture = linkedFixture()

        assertEquals(GitRootKind.LINKED, GitWorktreeRootClassifier.classify(fixture.worktree, fixture.commonDir))

        fixture.cleanup()
    }

    @Test
    fun `classifies broken linked metadata as invalid`() {
        val fixture = linkedFixture()
        fixture.gitDir.resolve("gitdir").writeText("${fixture.otherWorktree.resolve(".git")}\n")

        assertEquals(null, GitWorktreeRootClassifier.classify(fixture.worktree, fixture.commonDir))

        fixture.cleanup()
    }

    private fun linkedFixture(): Fixture {
        val repository = Files.createTempDirectory("root-classifier-repo")
        val commonDir = repository.resolve(".git").also { it.createDirectories() }
        val worktree = Files.createTempDirectory("root-classifier-linked")
        val otherWorktree = Files.createTempDirectory("root-classifier-other")
        val gitDir = commonDir.resolve("worktrees/linked").also { it.createDirectories() }
        worktree.resolve(".git").writeText("gitdir: $gitDir\n")
        gitDir.resolve("commondir").writeText("../..\n")
        gitDir.resolve("gitdir").writeText("${worktree.resolve(".git")}\n")
        return Fixture(repository, commonDir, worktree, otherWorktree, gitDir)
    }

    private data class Fixture(
        val repository: java.nio.file.Path,
        val commonDir: java.nio.file.Path,
        val worktree: java.nio.file.Path,
        val otherWorktree: java.nio.file.Path,
        val gitDir: java.nio.file.Path,
    ) {
        fun cleanup() {
            repository.toFile().deleteRecursively()
            worktree.toFile().deleteRecursively()
            otherWorktree.toFile().deleteRecursively()
        }
    }
}
