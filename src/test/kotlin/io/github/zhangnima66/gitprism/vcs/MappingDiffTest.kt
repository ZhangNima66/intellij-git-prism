package io.github.zhangnima66.gitprism.vcs

import git4idea.GitVcs
import io.github.zhangnima66.gitprism.util.normalized
import io.github.zhangnima66.gitprism.util.realOrNormalized
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MappingDiffTest {

    private fun tempDir(): Path = Files.createTempDirectory("md-test")

    @Test
    fun `preserve non-git mappings`() {
        val current = listOf(VcsRootMapping("/tmp", "Mercurial"))
        assertNull(MappingDiff.compute(current, emptySet()))
    }

    @Test
    fun `preserve default empty-directory mapping`() {
        val current = listOf(VcsRootMapping("", GitVcs.NAME))
        assertNull(MappingDiff.compute(current, emptySet()))
    }

    @Test
    fun `preserve Git mapping when the path cannot be parsed`() {
        val current = listOf(VcsRootMapping("\u0000", GitVcs.NAME))

        assertNull(MappingDiff.compute(current, emptySet()))
    }

    @Test
    fun `keep valid git repository mapping`() {
        val dir = tempDir().also { it.resolve(".git").createDirectories() }
        val path = dir.normalized().toString()
        val current = listOf(VcsRootMapping(path, GitVcs.NAME))
        assertNull(MappingDiff.compute(current, emptySet()))
        dir.toFile().deleteRecursively()
    }

    @Test
    fun `delete mapping with non-existent path`() {
        val current = listOf(VcsRootMapping("/nonexistent/path", GitVcs.NAME))
        val result = MappingDiff.compute(current, emptySet())
        assertNotNull(result)
        assertTrue(result.isEmpty())
    }

    @Test
    fun `preserve manual mapping without dot git even when reported invalid`() {
        val dir = tempDir()
        val current = listOf(VcsRootMapping(dir.toString(), GitVcs.NAME))

        assertNull(MappingDiff.compute(current, emptySet(), invalidPaths = setOf(dir)))
        dir.toFile().deleteRecursively()
    }

    @Test
    fun `add missing linked worktree paths`() {
        val dir = tempDir().also { it.resolve(".git").createDirectories() }
        val path = dir.normalized()
        val result = MappingDiff.compute(emptyList(), setOf(path))
        assertNotNull(result)
        assertEquals(1, result.size)
        assertEquals(path.realOrNormalized().toString(), result[0].directory)
        assertEquals(GitVcs.NAME, result[0].vcs)
        dir.toFile().deleteRecursively()
    }

    @Test
    fun `return null when no changes needed`() {
        val dir = tempDir().also { it.resolve(".git").createDirectories() }
        val path = dir.normalized()
        val current = listOf(VcsRootMapping(path.toString(), GitVcs.NAME))
        assertNull(MappingDiff.compute(current, setOf(path)))
        dir.toFile().deleteRecursively()
    }

    @Test
    fun `sort new mappings deterministically`() {
        val dir = tempDir()
        val dir1 = dir.resolve("b").also { it.resolve(".git").createDirectories() }
        val dir2 = dir.resolve("a").also { it.resolve(".git").createDirectories() }
        val result = MappingDiff.compute(emptyList(), setOf(dir1.normalized(), dir2.normalized()))
        assertNotNull(result)
        assertEquals(2, result.size)
        assertTrue(result[0].directory.endsWith("/a"))
        assertTrue(result[1].directory.endsWith("/b"))
        dir.toFile().deleteRecursively()
    }

    @Test
    fun `repository validation failure cannot remove a non-linked mapping`() {
        val dir = tempDir().also { it.resolve(".git").createDirectories() }
        val current = listOf(VcsRootMapping(dir.toString(), GitVcs.NAME))

        assertNull(MappingDiff.compute(current, emptySet()) { false })
        dir.toFile().deleteRecursively()
    }

    @Test
    fun `preserve mapping with dangling non-linked gitdir file`() {
        val dir = tempDir()
        dir.resolve(".git").writeText("gitdir: ${dir.resolve("missing-gitdir")}\n")
        val current = listOf(VcsRootMapping(dir.toString(), GitVcs.NAME))

        assertNull(MappingDiff.compute(current, emptySet()))
        dir.toFile().deleteRecursively()
    }

    @Test
    fun `keep desired mapping with valid gitdir file`() {
        val repo = tempDir().also { it.resolve(".git").createDirectories() }
        val gitdir = repo.resolve(".git/worktrees/wt1")
        gitdir.createDirectories()
        val dir = tempDir().resolve("wt")
        dir.createDirectories()
        dir.resolve(".git").writeText("gitdir: $gitdir\n")
        gitdir.resolve("commondir").writeText("../..\n")
        gitdir.resolve("gitdir").writeText("${dir.resolve(".git")}\n")
        val path = dir.normalized().toString()
        val current = listOf(VcsRootMapping(path, GitVcs.NAME))
        assertNull(MappingDiff.compute(current, setOf(dir)))
        dir.toFile().deleteRecursively()
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `delete mapping with broken linked association`() {
        val repo = tempDir().also { it.resolve(".git/worktrees/wt1").createDirectories() }
        val gitdir = repo.resolve(".git/worktrees/wt1")
        val dir = tempDir().resolve("wt")
        dir.createDirectories()
        dir.resolve(".git").writeText("gitdir: $gitdir\n")
        val current = listOf(VcsRootMapping(dir.normalized().toString(), GitVcs.NAME))

        val result = MappingDiff.compute(current, emptySet())

        assertNotNull(result)
        assertTrue(result.isEmpty())
        dir.toFile().deleteRecursively()
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `do not re-add a linked mapping whose metadata disappeared after the scan`() {
        val repo = tempDir()
        try {
            repo.resolve(".git").createDirectories()
            val linked = repo.resolve("linked").createDirectories()
            linked.resolve(".git").writeText("gitdir: ../.git/worktrees/linked\n")
            val current = listOf(VcsRootMapping(linked.toString(), GitVcs.NAME))
            val scanned = setOf(linked)

            val result = assertNotNull(MappingDiff.compute(current, scanned))
            assertTrue(result.isEmpty())
            assertNull(MappingDiff.compute(result, scanned))
        } finally {
            repo.toFile().deleteRecursively()
        }
    }

    @Test
    fun `preserve primary mapping even when path is reported invalid`() {
        val dir = tempDir().also { it.resolve(".git").createDirectories() }
        val path = dir.normalized()
        val current = listOf(VcsRootMapping(path.toString(), GitVcs.NAME))

        assertNull(MappingDiff.compute(current, emptySet(), invalidPaths = setOf(path)))
        dir.toFile().deleteRecursively()
    }

    @Test
    fun `empty desired set removes linked mapping but keeps primary mapping`() {
        val repo = tempDir().also { it.resolve(".git/worktrees/wt1").createDirectories() }
        val commonDir = repo.resolve(".git")
        val linked = tempDir().also { it.createDirectories() }
        val gitdir = commonDir.resolve("worktrees/wt1")
        linked.resolve(".git").writeText("gitdir: $gitdir\n")
        gitdir.resolve("commondir").writeText("../..\n")
        gitdir.resolve("gitdir").writeText("${linked.resolve(".git")}\n")

        val current = listOf(
            VcsRootMapping(repo.toString(), GitVcs.NAME),
            VcsRootMapping(linked.toString(), GitVcs.NAME),
        )
        val result = MappingDiff.compute(current, desiredLinked = emptySet())

        assertNotNull(result)
        assertEquals(listOf(repo.toString()), result.map { it.directory })
        linked.toFile().deleteRecursively()
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `preserve submodule mapping`() {
        val repo = tempDir().also { it.resolve(".git/modules/submodule").createDirectories() }
        val submodule = tempDir().also { it.createDirectories() }
        submodule.resolve(".git").writeText("gitdir: ${repo.resolve(".git/modules/submodule")}\n")
        val current = listOf(VcsRootMapping(submodule.toString(), GitVcs.NAME))

        assertNull(MappingDiff.compute(current, desiredLinked = emptySet()))

        submodule.toFile().deleteRecursively()
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `preserve submodule mapping when its relative gitdir is missing`() {
        val repo = tempDir()
        try {
            repo.resolve(".git/modules").createDirectories()
            val submodule = repo.resolve("lib2").createDirectories()
            submodule.resolve(".git").writeText("gitdir: ../.git/modules/lib2\n")
            val current = listOf(VcsRootMapping(submodule.toString(), GitVcs.NAME))

            assertNull(MappingDiff.compute(current, desiredLinked = emptySet()))
        } finally {
            repo.toFile().deleteRecursively()
        }
    }

    @Test
    fun `existing symlink mapping satisfies canonical desired path`() {
        val dir = tempDir().also { it.resolve(".git").createDirectories() }
        val canonical = dir.realOrNormalized()
        if (canonical == dir) {
            // 无 symlink 环境（如 /var 不是 /private/var 的 symlink），跳过
            dir.toFile().deleteRecursively()
            return
        }
        val current = listOf(VcsRootMapping(dir.toString(), GitVcs.NAME))
        // desired 是 canonical 形式，已有 mapping 是 symlink 形式 —— 不应重复添加
        assertNull(MappingDiff.compute(current, setOf(canonical)))
        dir.toFile().deleteRecursively()
    }
}
