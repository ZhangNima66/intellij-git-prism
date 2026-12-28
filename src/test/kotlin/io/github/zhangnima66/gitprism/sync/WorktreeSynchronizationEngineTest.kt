package io.github.zhangnima66.gitprism.sync

import io.github.zhangnima66.gitprism.git.RepositoryScanResult
import io.github.zhangnima66.gitprism.vcs.VcsRootMapping
import io.github.zhangnima66.gitprism.vcs.VcsRootMappingStore
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
            Files.writeString(it.resolve(".git"), "gitdir: ${dir.resolve("worktrees").resolve("linked")}")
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
