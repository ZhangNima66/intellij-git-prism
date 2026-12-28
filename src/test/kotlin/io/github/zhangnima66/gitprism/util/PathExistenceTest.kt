package io.github.zhangnima66.gitprism.util

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PathExistenceTest {

    @Test
    fun `reports existing path`() {
        val directory = Files.createTempDirectory("path-exists")

        assertTrue(pathExists(directory))

        directory.toFile().deleteRecursively()
    }

    @Test
    fun `reports missing path`() {
        val directory = Files.createTempDirectory("path-missing")
        directory.toFile().deleteRecursively()

        assertFalse(pathExists(directory))
    }
}
