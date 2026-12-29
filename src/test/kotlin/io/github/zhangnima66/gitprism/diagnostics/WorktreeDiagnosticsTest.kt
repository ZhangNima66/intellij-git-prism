package io.github.zhangnima66.gitprism.diagnostics

import io.github.zhangnima66.gitprism.git.GitCommandRunner
import io.github.zhangnima66.gitprism.git.GitRepositoryScanner
import io.github.zhangnima66.gitprism.sync.WorktreeSynchronizationEngine
import io.github.zhangnima66.gitprism.testing.RecordingRunner
import io.github.zhangnima66.gitprism.testing.linkWorktree
import io.github.zhangnima66.gitprism.vcs.VcsRootMapping
import io.github.zhangnima66.gitprism.vcs.VcsRootMappingStore
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorktreeDiagnosticsTest {
    private val root = Files.createTempDirectory("diagnostics").toRealPath()
    private val primary = Files.createDirectory(root.resolve("primary"))
    private val common = Files.createDirectory(primary.resolve(".git"))
    private val linked = Files.createDirectory(root.resolve("linked")).also { linkWorktree(it, common, "wt") }
    private val list = listOf("worktree", "list", "--porcelain", "-z")
    private val resolve = listOf("rev-parse", "--git-common-dir")
    private val runner = RecordingRunner.create().expect(primary, resolve, 0, ".git")
    private var mappings = listOf(VcsRootMapping("", "Git"))
    private var writes = 0
    private var prepared = 0
    private var disposed = false
    private var onEdt = false
    private var duringScan: () -> Unit = {}

    private val scanner = GitRepositoryScanner(GitCommandRunner { directory, arguments ->
        assertFalse(onEdt)
        if (arguments == list) duringScan()
        runner.run(directory, arguments)
    })

    private val engine = WorktreeSynchronizationEngine(
        mappingStore = object : VcsRootMappingStore {
            override fun getMappings() = mappings.also { assertTrue(onEdt) }
            override fun replaceMappings(mappings: List<VcsRootMapping>) {
                assertTrue(onEdt)
                writes++
                this@WorktreeDiagnosticsTest.mappings = mappings
            }
        },
        discoverGitRoots = { assertTrue(onEdt); listOf(primary) },
        scanRepositories = scanner::scan,
        runOnEdt = { action -> onEdt = true; action(); onEdt = false },
        isDisposed = { disposed },
        prepareNewRoot = { prepared++ },
    )

    @AfterTest
    fun cleanup() {
        root.toFile().deleteRecursively()
    }

    @Test
    fun `reading a multi-repository preview uses the actual mapping plan and never prepares or writes`() {
        val other = Files.createDirectories(root.resolve("other/.git")).parent
        val old = root.resolve("removed")
        mappings += VcsRootMapping(other.toString(), "Git")
        mappings += VcsRootMapping(old.toString(), "Git")
        mappings += VcsRootMapping(root.resolve("hg").toString(), "Mercurial")
        runner.expect(primary, list, 0, "worktree $primary\u0000\u0000worktree $linked\u0000\u0000")
            .expect(other, resolve, 0, ".git")
            .expect(other, list, 0, "worktree $other\n\n")
        val report = worktreeDiagnostics(engine.preview()!!, mapOf(common to common.resolve("worktrees")))
        assertEquals(2, runner.calls.count { it.second == list })
        assertContains(report.summary, "仓库 2")
        assertContains(report.summary, "关联 1")
        assertContains(report.summary, "Git 映射 3")
        assertContains(report.summary, "待新增 1")
        assertContains(report.summary, "待移除 1")
        assertContains(report.details, common.resolve("worktrees").toString())
        assertContains(report.details, other.resolve(".git").toString())
        assertContains(report.details, "未注册")
        assertEquals("新增", report.rows.single { it.path == linked.toString() }.change)
        assertEquals("移除", report.rows.single { it.path == old.toString() }.change)
        assertEquals("保留", report.rows.single { it.mapping == "Mercurial" }.change)
        assertEquals(0, writes)
        assertEquals(0, prepared)

        assertTrue(engine.synchronize().applied)
        val refreshed = worktreeDiagnostics(engine.preview()!!, mapOf(common to common))
        assertContains(refreshed.summary, "待新增 0")
        assertContains(refreshed.summary, "待移除 0")
        assertContains(refreshed.details, "等待 worktrees")
        assertEquals("Git", refreshed.rows.single { it.path == linked.toString() }.mapping)
        assertEquals(1, writes)
        assertEquals(1, prepared)
    }

    @Test
    fun `canonical match keeps original mapping visible without a duplicate`() {
        val alias = Files.createSymbolicLink(root.resolve("alias"), linked)
        mappings += VcsRootMapping(alias.toString(), "Git")
        runner.expect(primary, list, 0, "worktree $primary\n\nworktree $linked\n\n")
        val report = worktreeDiagnostics(engine.preview()!!, null)
        assertContains(report.details, "未知")
        val row = report.rows.single { it.path.contains(linked.toString()) }
        assertContains(row.path, alias.toString())
        assertEquals("保留", row.change)
        assertEquals(1, runner.calls.count { it.second == list })
    }

    @Test
    fun `unreadable Git list and unresolved roots are visible while empty result still removes linked mapping`() {
        val broken = Files.createDirectories(root.resolve("broken/.git")).parent
        mappings += VcsRootMapping(linked.toString(), "Git")
        mappings += VcsRootMapping(broken.toString(), "Git")
        runner.expect(primary, list, 1, "", "broken").expect(broken, resolve, 1, "")
        val report = worktreeDiagnostics(engine.preview()!!, emptyMap())
        assertContains(report.summary, "扫描异常 2")
        assertContains(report.details, "无法确认")
        assertContains(report.details, broken.toString())
        assertContains(report.details, "未注册")
        assertEquals("移除", report.rows.single { it.path == linked.toString() }.change)
        assertEquals(0, writes)
    }

    @Test
    fun `malformed list cannot look like a healthy scan`() {
        runner.expect(primary, list, 0, "worktree $primary\u0000")
        val report = worktreeDiagnostics(engine.preview()!!, emptyMap())
        assertContains(report.summary, "扫描异常 1")
        assertContains(report.details, "无法确认")
        assertContains(report.details, primary.toString())
    }

    @Test
    fun `a concurrent mapping edit invalidates the read-only report without triggering a sync`() {
        runner.expect(primary, list, 0, "worktree $primary\n\nworktree $linked\n\n")
        duringScan = { mappings += VcsRootMapping(linked.toString(), "Git") }
        val error = assertFailsWith<IllegalStateException> { engine.preview() }
        assertContains(error.message.orEmpty(), "刷新")
        assertEquals(0, writes)
        assertEquals(0, prepared)
        assertEquals(1, runner.calls.count { it.second == list })
    }

    @Test
    fun `closing during Git scan drops the report`() {
        runner.expect(primary, list, 0, "worktree $primary\n\nworktree $linked\n\n")
        duringScan = { disposed = true }
        assertNull(engine.preview())
        assertEquals(0, writes)
    }

    @Test
    fun `a conflicting VCS and prunable entry cannot masquerade as added Git mappings`() {
        val gone = root.resolve("gone")
        mappings += VcsRootMapping(linked.toString(), "Mercurial")
        runner.expect(primary, list, 0, "worktree $primary\n\nworktree $linked\n\nworktree $gone\nprunable\n\n")
        val report = worktreeDiagnostics(engine.preview()!!, emptyMap())
        assertContains(report.summary, "待新增 0")
        assertTrue(report.rows.any { it.path == linked.toString() && it.change == "映射冲突" })
        assertEquals("可清理", report.rows.single { it.path == gone.toString() }.git)
        assertEquals(0, writes)
    }

    @Test
    fun `closed project skips preview`() {
        disposed = true
        assertNull(engine.preview())
        assertTrue(runner.calls.isEmpty())
    }
}
