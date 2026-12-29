package io.github.zhangnima66.gitprism.sync

import io.github.zhangnima66.gitprism.git.RepositoryScanResult
import io.github.zhangnima66.gitprism.testing.linkWorktree
import io.github.zhangnima66.gitprism.vcs.VcsRootMapping
import io.github.zhangnima66.gitprism.vcs.VcsRootMappingStore
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WorktreeSynchronizationEngineTest {

    private fun engine(
        mappings: List<VcsRootMapping>,
        gitRoots: List<Path> = emptyList(),
        scanResult: RepositoryScanResult = RepositoryScanResult(emptySet(), emptySet()),
    ): WorktreeSynchronizationEngine {
        var mappingState = mappings
        return WorktreeSynchronizationEngine(
            mappingStore = object : VcsRootMappingStore {
                override fun getMappings() = mappingState
                override fun replaceMappings(newMappings: List<VcsRootMapping>) {
                    mappingState = newMappings
                }
            },
            discoverGitRoots = { gitRoots },
            scanRepositories = { scanResult },
            runOnEdt = { it() },
        )
    }

    @Test
    fun `only newly added directories are prepared before the EDT write`() {
        val root = tempGitRepo().toRealPath()
        val linked = tempGitRepo().toRealPath()
        var currentMappings = listOf(VcsRootMapping(root.toString(), "Git"))
        val prepared = mutableListOf<Path>()
        var onEdt = false
        val engine = WorktreeSynchronizationEngine(
            mappingStore = object : VcsRootMappingStore {
                override fun getMappings() = currentMappings
                override fun replaceMappings(mappings: List<VcsRootMapping>) {
                    assertTrue(onEdt)
                    assertEquals(listOf(linked), prepared)
                    currentMappings = mappings
                }
            },
            discoverGitRoots = { listOf(root) },
            scanRepositories = { RepositoryScanResult(setOf(root), setOf(linked)) },
            runOnEdt = { action -> onEdt = true; action(); onEdt = false },
            prepareNewRoot = {
                assertFalse(onEdt)
                prepared.add(it)
            },
        )
        try {
            assertTrue(engine.synchronize().applied)
            assertFalse(engine.synchronize().applied)
            assertEquals(listOf(linked), prepared)
        } finally {
            root.toFile().deleteRecursively()
            linked.toFile().deleteRecursively()
        }
    }

    @Test
    fun `no-op when nothing changes`() {
        val outcome = engine(emptyList()).synchronize()
        assertFalse(outcome.applied)
        assertFalse(outcome.rescanRequired)
    }

    @Test
    fun `empty scan removes only missing and linked Git mappings in one write`() {
        val repo = tempGitRepo()
        try {
            val linked = repo.resolve("linked").createDirectories()
            linkWorktree(linked, repo.resolve(".git"), "linked")
            val missing = repo.resolve("missing")
            val manual = repo.resolve("manual").createDirectories()
            manual.resolve(".git").writeText("unrecognized metadata")
            val submodule = repo.resolve("lib2").createDirectories()
            submodule.resolve(".git").writeText("gitdir: ../.git/modules/lib2\n")
            val keep = listOf(
                VcsRootMapping("", "Git"),
                VcsRootMapping(repo.toString(), "Git"),
                VcsRootMapping(missing.toString(), "Mercurial"),
                VcsRootMapping(manual.toString(), "Git"),
                VcsRootMapping(submodule.toString(), "Git"),
            )
            var current = keep.take(2) + VcsRootMapping(linked.toString(), "Git") +
                keep.drop(2) + VcsRootMapping(missing.toString(), "Git")
            var writes = 0
            val engine = WorktreeSynchronizationEngine(
                mappingStore = object : VcsRootMappingStore {
                    override fun getMappings() = current
                    override fun replaceMappings(mappings: List<VcsRootMapping>) {
                        current = mappings
                        writes++
                    }
                },
                discoverGitRoots = { emptyList() },
                scanRepositories = {
                    RepositoryScanResult(emptySet(), emptySet(), invalidRootPaths = setOf(manual, submodule))
                },
                runOnEdt = { it() },
            )

            assertTrue(engine.synchronize().applied)
            assertFalse(engine.synchronize().applied)
            assertEquals(1, writes)
            assertEquals(keep.size, current.size)
            keep.forEachIndexed { index, mapping -> assertSame(mapping, current[index]) }
        } finally {
            repo.toFile().deleteRecursively()
        }
    }

    @Test
    fun `add linked worktree mapping`() {
        val dir = tempGitRepo()
        val outcome = engine(
            mappings = emptyList(),
            gitRoots = listOf(dir),
            scanResult = RepositoryScanResult(setOf(dir), setOf(dir)),
        ).synchronize()
        assertTrue(outcome.applied)
        assertEquals(dir, outcome.commonDirs.single())
        dir.toFile().deleteRecursively()
    }

    @Test
    fun `scan failure preserves existing mappings`() {
        val dir = tempGitRepo()
        val path = dir.toString()
        val outcome = engine(
            mappings = listOf(VcsRootMapping(path, "Git")),
            gitRoots = listOf(dir),
            scanResult = RepositoryScanResult(setOf(dir), emptySet()), // no linked found
        ).synchronize()
        assertFalse(outcome.applied)
        assertEquals(setOf(dir), outcome.commonDirs)
        dir.toFile().deleteRecursively()
    }

    @Test
    fun `snapshot drift triggers rescan`() {
        val dir = tempGitRepo()
        val linked = Files.createTempDirectory("linked").also {
            linkWorktree(it, dir.resolve(".git"), "linked")
        }
        var mappings = listOf<VcsRootMapping>()
        var edtCalls = 0
        val eng = WorktreeSynchronizationEngine(
            mappingStore = object : VcsRootMappingStore {
                override fun getMappings() = mappings
                override fun replaceMappings(newMappings: List<VcsRootMapping>) {
                    mappings = newMappings
                }
            },
            discoverGitRoots = { listOf(dir) },
            scanRepositories = { RepositoryScanResult(setOf(dir), setOf(linked)) },
            runOnEdt = { action ->
                edtCalls++
                if (edtCalls > 1) mappings = listOf(VcsRootMapping("/other", "Git"))
                action()
            },
        )
        val outcome = eng.synchronize()
        assertTrue(outcome.rescanRequired)
        assertFalse(outcome.applied)
        dir.toFile().deleteRecursively()
        linked.toFile().deleteRecursively()
    }

    @Test
    fun `disposed project skips sync`() {
        val outcome = WorktreeSynchronizationEngine(
            mappingStore = object : VcsRootMappingStore {
                override fun getMappings(): List<VcsRootMapping> = emptyList()
                override fun replaceMappings(mappings: List<VcsRootMapping>) {}
            },
            discoverGitRoots = { emptyList() },
            scanRepositories = { RepositoryScanResult(emptySet(), emptySet()) },
            runOnEdt = { it() },
            isDisposed = { true },
        ).synchronize()
        assertFalse(outcome.applied)
    }

    private fun tempGitRepo(): Path {
        val dir = Files.createTempDirectory("engine-test")
        dir.resolve(".git").createDirectories()
        return dir
    }
}
