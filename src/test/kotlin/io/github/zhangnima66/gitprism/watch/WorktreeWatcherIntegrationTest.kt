package io.github.zhangnima66.gitprism.watch

import io.github.zhangnima66.gitprism.git.GitCommandResult
import io.github.zhangnima66.gitprism.git.GitCommandRunner
import io.github.zhangnima66.gitprism.git.GitRepositoryScanner
import io.github.zhangnima66.gitprism.sync.SyncScheduler
import io.github.zhangnima66.gitprism.sync.WorktreeSynchronizationEngine
import io.github.zhangnima66.gitprism.vcs.VcsRootMapping
import io.github.zhangnima66.gitprism.vcs.VcsRootMappingStore
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorktreeWatcherIntegrationTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var repo: Path
    private lateinit var linked: Path
    private lateinit var moved: Path
    private val scans = LinkedBlockingQueue<Scan>()

    @Before
    fun init() {
        repo = tmp.newFolder("primary").toPath().toRealPath()
        linked = repo.resolveSibling("linked")
        moved = repo.resolveSibling("moved path")
        git("init", "-b", "main")
        git("commit", "--allow-empty", "-m", "initial")
    }

    @Test
    fun `external move of an existing worktree replaces its mapping without a manual sync`() {
        git("worktree", "add", "--detach", linked.toString())
        withWatcher {
            expectScan(true, linked)
            git("worktree", "move", linked.toString(), moved.toString())
            expectScan(true, moved)
        }
    }

    @Test
    fun `staging and committing in a linked worktree do not request a scan`() {
        git("worktree", "add", "--detach", linked.toString())
        withWatcher {
            expectScan(true, linked)
            Files.writeString(linked.resolve("change.txt"), "updated")
            git("-C", linked.toString(), "add", "change.txt")
            git("-C", linked.toString(), "commit", "-m", "ordinary change")
            assertNull(scans.poll(2500, TimeUnit.MILLISECONDS))
        }
    }

    @Test
    fun `a newly registered child and its sibling stay observable across removal`() {
        val sibling = repo.resolveSibling("sibling")
        git("worktree", "add", "--detach", sibling.toString())
        withWatcher {
            expectScan(true, sibling)
            git("worktree", "add", "--detach", linked.toString())
            expectScan(true, sibling, linked)
            git("worktree", "move", linked.toString(), moved.toString())
            expectScan(true, sibling, moved)
            git("worktree", "remove", moved.toString())
            expectScan(true, sibling)
            git("worktree", "move", sibling.toString(), moved.toString())
            expectScan(true, moved)
        }
    }

    @Test
    fun `first add lock unlock last removal and re-add keep the watcher live`() {
        withWatcher {
            expectScan(false)
            git("worktree", "add", "--detach", linked.toString())
            expectScan(true, linked)
            git("worktree", "lock", linked.toString())
            expectScan(false, linked)
            git("worktree", "unlock", linked.toString())
            expectScan(false, linked)
            git("worktree", "remove", linked.toString())
            expectScan(true)
            git("worktree", "add", "--detach", linked.toString())
            expectScan(true, linked)
            git("worktree", "move", linked.toString(), moved.toString())
            expectScan(true, moved)
        }
    }

    private data class Scan(val applied: Boolean, val mappings: List<VcsRootMapping>)

    private fun expectScan(applied: Boolean, vararg worktrees: Path) {
        val expected = (listOf(repo) + worktrees).map { VcsRootMapping(it.toString(), "Git") }
        assertEquals(Scan(applied, expected), scans.poll(5, TimeUnit.SECONDS))
    }

    private fun withWatcher(test: () -> Unit) {
        val store = object : VcsRootMappingStore {
            var roots = listOf(VcsRootMapping(repo.toString(), "Git"))
            override fun getMappings() = roots
            override fun replaceMappings(mappings: List<VcsRootMapping>) {
                roots = mappings
            }
        }
        val engine = WorktreeSynchronizationEngine(
            mappingStore = store,
            discoverGitRoots = { listOf(repo) },
            scanRepositories = GitRepositoryScanner(runner)::scan,
            runOnEdt = { it() },
        )
        val watchExecutor = Executors.newCachedThreadPool()
        val syncExecutor = Executors.newSingleThreadScheduledExecutor()
        lateinit var scheduler: SyncScheduler
        val watcher = WorktreeWatcher(watchExecutor, { scheduler.requestSync() })
        scheduler = SyncScheduler(syncExecutor, {
            engine.synchronize().also { scans.add(Scan(it.applied, store.roots)) }
        }, watcher)
        try {
            watcher.start()
            scheduler.syncNow() // Startup only. Subsequent scans must come from filesystem events.
            test()
        } finally {
            scheduler.dispose()
            watcher.dispose()
            syncExecutor.shutdownNow()
            watchExecutor.shutdown()
            assertTrue(watchExecutor.awaitTermination(3, TimeUnit.SECONDS))
        }
    }

    private val runner = GitCommandRunner { directory, args ->
        val command = listOf("git", "-c", "user.name=Prism Test", "-c", "user.email=test@example.org") + args
        val process = ProcessBuilder(command).directory(directory.toFile()).apply {
            environment().keys.removeIf { it.startsWith("GIT_") }
            environment()["GIT_CONFIG_NOSYSTEM"] = "1"
            environment()["GIT_CONFIG_GLOBAL"] = "/dev/null"
        }.start()
        val stdout = process.inputStream.bufferedReader().use { it.readText() }
        val stderr = process.errorStream.bufferedReader().use { it.readText() }
        GitCommandResult(process.waitFor(), stdout, stderr)
    }

    private fun git(vararg args: String) {
        val result = runner.run(repo, args.toList())
        assertEquals(0, result.exitCode, result.stderr)
    }
}
