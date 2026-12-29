package io.github.zhangnima66.gitprism.vcs

import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GitRepositoryValidityTest {

    @Test
    fun `submodule repository validity still requires the target gitdir`() {
        val repo = Files.createTempDirectory("git-validity")
        try {
            val submodule = repo.resolve("lib2").createDirectories()
            submodule.resolve(".git").writeText("gitdir: ../.git/modules/lib2\n")

            assertFalse(submodule.isValidGitRepository())
            repo.resolve(".git/modules/lib2").createDirectories()
            assertTrue(submodule.isValidGitRepository())
        } finally {
            repo.toFile().deleteRecursively()
        }
    }

    @Test
    fun `dangling git entry is invalid`() {
        val repository = Files.createTempDirectory("git-validity")
        Files.createSymbolicLink(repository.resolve(".git"), repository.resolve("missing-git-entry"))

        assertFalse(repository.isValidGitRepository())

        repository.toFile().deleteRecursively()
    }
}
