package io.github.zhangnima66.gitprism.git

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GitLinkedWorktreeValidatorTest {

    @Test
    fun `accepts linked worktree with bidirectional metadata`() {
        val fixture = fixture()

        assertTrue(GitLinkedWorktreeValidator.isLinkedWorktree(fixture.worktree, fixture.commonDir))

        fixture.cleanup()
    }

    @Test
    fun `accepts relative gitdir and commondir paths`() {
        val fixture = fixture(relativeMetadata = true)

        assertTrue(GitLinkedWorktreeValidator.isValid(fixture.worktree, fixture.commonDir))

        fixture.cleanup()
    }

    @Test
    fun `rejects missing linked git directory`() {
        val fixture = fixture()
        fixture.gitDir.toFile().deleteRecursively()

        assertFalse(GitLinkedWorktreeValidator.isValid(fixture.worktree, fixture.commonDir))

        fixture.cleanup()
    }

    @Test
    fun `rejects mismatched common directory`() {
        val fixture = fixture()
        fixture.gitDir.resolve("commondir").writeText("other")

        assertFalse(GitLinkedWorktreeValidator.isValid(fixture.worktree, fixture.commonDir))

        fixture.cleanup()
    }

    @Test
    fun `rejects mismatched reverse gitdir`() {
        val fixture = fixture()
        fixture.gitDir.resolve("gitdir").writeText(fixture.otherWorktree.resolve(".git").toString())

        assertFalse(GitLinkedWorktreeValidator.isValid(fixture.worktree, fixture.commonDir))

        fixture.cleanup()
    }

    @Test
    fun `rejects worktree outside common worktrees directory`() {
        val fixture = fixture(outsideCommonWorktrees = true)

        assertFalse(GitLinkedWorktreeValidator.isValid(fixture.worktree, fixture.commonDir))

        fixture.cleanup()
    }

    @Test
    fun `recognizes linked gitdir when common dir is not named dot git`() {
        val repository = Files.createTempDirectory("linked-validator-common")
        val gitDir = repository.resolve("module-git/worktrees/linked").also { it.createDirectories() }
        val worktree = Files.createTempDirectory("linked-validator-worktree")
        worktree.resolve(".git").writeText("gitdir: $gitDir\n")

        assertTrue(GitLinkedWorktreeValidator.isWorktreeGitDir(worktree))

        worktree.toFile().deleteRecursively()
        repository.toFile().deleteRecursively()
    }

    @Test
    fun `does not classify nested submodule worktrees as linked`() {
        val repository = Files.createTempDirectory("nested-submodule-repo")
        val gitDir = repository.resolve(".git/modules/submodule/worktrees/linked").also { it.createDirectories() }
        val worktree = Files.createTempDirectory("nested-submodule-worktree")
        worktree.resolve(".git").writeText("gitdir: $gitDir\n")

        assertFalse(GitLinkedWorktreeValidator.isWorktreeGitDir(worktree))

        repository.toFile().deleteRecursively()
        worktree.toFile().deleteRecursively()
    }

    private fun fixture(
        relativeMetadata: Boolean = false,
        outsideCommonWorktrees: Boolean = false,
    ): Fixture {
        val repository = Files.createTempDirectory("linked-validator-repo")
        val commonDir = repository.resolve(".git").also { it.createDirectories() }
        val worktree = Files.createTempDirectory("linked-validator-worktree")
        val otherWorktree = Files.createTempDirectory("linked-validator-other")
        val worktreesDir = commonDir.resolve("worktrees").also { it.createDirectories() }
        val gitDir = if (outsideCommonWorktrees) {
            repository.resolve("outside").also { it.createDirectories() }
        } else {
            worktreesDir.resolve("linked").also { it.createDirectories() }
        }

        val gitdirValue = if (relativeMetadata) {
            worktree.relativize(gitDir).toString()
        } else {
            gitDir.toString()
        }
        worktree.resolve(".git").writeText("gitdir: $gitdirValue\n")

        val commondirValue = if (relativeMetadata) {
            gitDir.relativize(commonDir).toString()
        } else {
            commonDir.toString()
        }
        gitDir.resolve("commondir").writeText(commondirValue + "\n")

        val reverseGitdirValue = if (relativeMetadata) {
            gitDir.relativize(worktree.resolve(".git")).toString()
        } else {
            worktree.resolve(".git").toString()
        }
        gitDir.resolve("gitdir").writeText(reverseGitdirValue + "\n")

        return Fixture(repository, commonDir, worktree, otherWorktree, gitDir)
    }

    private data class Fixture(
        val repository: Path,
        val commonDir: Path,
        val worktree: Path,
        val otherWorktree: Path,
        val gitDir: Path,
    ) {
        fun cleanup() {
            repository.toFile().deleteRecursively()
            worktree.toFile().deleteRecursively()
            otherWorktree.toFile().deleteRecursively()
        }
    }
}
