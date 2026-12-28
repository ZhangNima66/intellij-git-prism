package io.github.zhangnima66.gitprism.sync

import io.github.zhangnima66.gitprism.git.GitRootKind
import io.github.zhangnima66.gitprism.git.GitWorktreeRootClassifier
import io.github.zhangnima66.gitprism.git.RepositoryScanResult
import io.github.zhangnima66.gitprism.vcs.VcsRootMapping
import io.github.zhangnima66.gitprism.vcs.VcsRootMappingStore
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorktreeMappingLifecycleTest {
    private val linked = VcsRootMapping("/feature", "Git")
    private val keep = listOf(
        VcsRootMapping("", "Git"), VcsRootMapping("/main", "Git"),
        VcsRootMapping("/feature", "Mercurial"), VcsRootMapping("/submodule", "Git"),
        VcsRootMapping("/unknown", "Git"), VcsRootMapping("/other", "Git"),
    )
    private var current = listOf(linked) + keep + VcsRootMapping("/manual", "Git")
    private var writes = 0
    private val store = object : VcsRootMappingStore {
        override fun getMappings() = current
        override fun replaceMappings(mappings: List<VcsRootMapping>) {
            writes++
            current = mappings
        }
    }
    private val lifecycle = WorktreeMappingLifecycle(store) { setOf(Path.of("/feature"), Path.of("/manual")) }

    @Test
    fun `close removes explicit linked Git mappings once including manual entries`() {
        lifecycle.beforeProjectClose()
        assertTrue(lifecycle.paused)
        assertEquals(keep, current)
        lifecycle.beforeProjectClose()
        assertEquals(1, writes)
        lifecycle.closeCancelled()
        assertFalse(lifecycle.paused)
    }

    @Test
    fun `only disabling or uninstalling this plugin cleans up`() {
        lifecycle.beforePluginUnload("Git4Idea", false)
        lifecycle.beforePluginUnload("io.github.zhangnima66.gitprism", true)
        assertFalse(lifecycle.paused)
        assertEquals(0, writes)
        lifecycle.beforePluginUnload("io.github.zhangnima66.gitprism", false)
        lifecycle.closeCancelled()
        assertTrue(lifecycle.paused)
        assertEquals(keep, current)
        assertEquals(1, writes)
    }

    @Test
    fun `preserve concurrent edits and do not write when no linked roots are known`() {
        WorktreeMappingLifecycle(store) { emptySet() }.beforeProjectClose()
        val edited = listOf(linked, VcsRootMapping("/user", "Git"))
        WorktreeMappingLifecycle(store) {
            current = edited
            setOf(Path.of("/feature"))
        }.beforeProjectClose()
        assertEquals(edited, current)
        assertEquals(0, writes)
    }

    @Test
    fun `close prevents in-flight scan from adding a root even when mappings did not change`() {
        current = emptyList()
        val engine = WorktreeSynchronizationEngine(
            mappingStore = store,
            discoverGitRoots = { emptyList() },
            scanRepositories = {
                lifecycle.beforeProjectClose()
                RepositoryScanResult(emptySet(), setOf(Path.of("/feature")))
            },
            runOnEdt = { it() },
            isDisposed = { lifecycle.paused },
        )
        assertFalse(engine.synchronize().applied)
        assertEquals(0, writes)
    }

    @Test
    fun `repository metadata must identify a direct linked worktree of the same common directory`() {
        val common = Path.of("/main/.git")
        val module = common.resolve("modules/sub")
        fun kind(gitDir: Path, commonDir: Path = common) =
            GitWorktreeRootClassifier.classifyResolved(gitDir, commonDir)
        assertEquals(GitRootKind.LINKED, kind(common.resolve("worktrees/wt")))
        assertEquals(GitRootKind.PRIMARY, kind(common))
        assertEquals(GitRootKind.PRIMARY, kind(module, module))
        assertEquals(null, kind(module.resolve("worktrees/wt"), module))
        assertEquals(null, kind(Path.of("/other/.git/worktrees/wt")))
        assertEquals(null, kind(common.resolve("modules/sub")))
    }
}
