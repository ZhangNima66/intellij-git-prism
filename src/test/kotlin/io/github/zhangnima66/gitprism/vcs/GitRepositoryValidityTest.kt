package io.github.zhangnima66.gitprism.vcs

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertFalse

class GitRepositoryValidityTest {

    @Test
    fun `dangling git entry is invalid`() {
        val repository = Files.createTempDirectory("git-validity")
        Files.createSymbolicLink(repository.resolve(".git"), repository.resolve("missing-git-entry"))

        assertFalse(repository.isValidGitRepository())

        repository.toFile().deleteRecursively()
    }
}
