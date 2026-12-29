package io.github.zhangnima66.gitprism.watch

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createDirectories
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorktreeWatcherTest {

    private fun watcher(
        sync: () -> Unit = {},
    ): Pair<WorktreeWatcher, ExecutorHolder> {
        val exec = Executors.newCachedThreadPool()
        val w = WorktreeWatcher(exec, sync)
        return w to ExecutorHolder(exec)
    }

    private class ExecutorHolder(val exec: java.util.concurrent.ExecutorService) {
        fun shutdown() = exec.shutdownNow()
    }

    @Test
    fun `metadata directories share one worker and ignore ordinary git activity`() {
        val commonDir = Files.createTempDirectory("wt-metadata")
        val worktrees = Files.createDirectory(commonDir.resolve("worktrees"))
        val children = List(4) { Files.createDirectory(worktrees.resolve("linked-$it")) }
        children.forEach { Files.writeString(it.resolve("gitdir"), "before") }
        val executor = Executors.newSingleThreadExecutor()
        val sync = CountDownLatch(1)
        val watcher = WorktreeWatcher(executor, { sync.countDown() })
        try {
            watcher.start()
            watcher.update(setOf(commonDir))
            for (child in children) {
                for (file in listOf("HEAD", "index", "index.lock", "gitdir.lock")) {
                    val path = child.resolve(file)
                    Files.writeString(path, "one")
                    Files.writeString(path, "two")
                    Files.delete(path)
                }
            }
            assertFalse(sync.await(2500, TimeUnit.MILLISECONDS), "ordinary writes must not request a scan")

            Files.writeString(children.last().resolve("gitdir"), "after")
            assertTrue(sync.await(3, TimeUnit.SECONDS), "an in-place gitdir rewrite must be observed")
        } finally {
            watcher.dispose()
            executor.shutdown()
            commonDir.toFile().deleteRecursively()
            assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS))
        }
    }

    @Test
    fun `snapshot reports actual targets and excludes failed and stopped registrations`() {
        val common = Files.createTempDirectory("wt-snapshot")
        val parent = Files.createDirectory(common.resolve("parent"))
        val failed = Files.createDirectory(common.resolve("failed"))
        val worktrees = Files.createDirectory(common.resolve("worktrees"))
        val executor = Executors.newCachedThreadPool()
        val stops = mutableMapOf<Path, () -> Unit>()
        val watcher = WorktreeWatcher(executor, {}, createWatcher = { path, _, _, stopped ->
            if (path == failed) null else {
                stops[path] = stopped
                val cancel: () -> Unit = {}
                cancel
            }
        })
        try {
            watcher.update(setOf(common, parent, failed))
            assertNull(watcher.registeredTargets())
            watcher.start()
            val before = watcher.registeredTargets()
            assertEquals(mapOf(common to worktrees, parent to parent), before)
            stops.getValue(worktrees)()
            assertEquals(mapOf(parent to parent), watcher.registeredTargets())
            assertEquals(worktrees, before?.get(common))
            watcher.dispose()
            assertNull(watcher.registeredTargets())
        } finally {
            watcher.dispose()
            executor.shutdownNow()
            common.toFile().deleteRecursively()
        }
    }

    @Test
    fun `waiting for worktrees ignores unrelated files and directories`() {
        val commonDir = Files.createTempDirectory("wt-common")
        val sync = CountDownLatch(1)
        val (w, holder) = watcher { sync.countDown() }
        try {
            w.start()
            w.update(setOf(commonDir))
            Files.createFile(commonDir.resolve("index.lock"))
            Files.createDirectory(commonDir.resolve("objects"))
            Files.createDirectory(commonDir.resolve("worktrees.tmp"))
            assertFalse(sync.await(2, TimeUnit.SECONDS), "unrelated entries must not trigger a scan")

            Files.createDirectory(commonDir.resolve("worktrees"))
            assertTrue(sync.await(3, TimeUnit.SECONDS), "the first worktrees directory must trigger a scan")
        } finally {
            w.dispose()
            holder.shutdown()
            commonDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `worktrees created during parent registration is still picked up`() {
        val commonDir = Files.createTempDirectory("wt-during-registration")
        val worktrees = commonDir.resolve("worktrees")
        val executor = Executors.newCachedThreadPool()
        val handoff = CountDownLatch(1)
        val sync = CountDownLatch(1)
        val watcher = WorktreeWatcher(executor, { sync.countDown() }, createWatcher = { path, _, _, _ ->
            if (path == commonDir) Files.createDirectory(worktrees)
            if (path == worktrees) handoff.countDown()
            val cancel: () -> Unit = {}
            cancel
        })
        try {
            watcher.start()
            watcher.update(setOf(commonDir))
            assertTrue(handoff.await(3, TimeUnit.SECONDS))
            assertTrue(sync.await(3, TimeUnit.SECONDS))
        } finally {
            watcher.dispose()
            executor.shutdownNow()
            commonDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `worktrees dir create triggers sync`() {
        val repo = Files.createTempDirectory("wt-create")
        val commonDir = repo.resolve(".git")
        commonDir.createDirectories()
        val worktrees = commonDir.resolve("worktrees")

        val syncCount = AtomicInteger(0)
        val latch = CountDownLatch(1)
        val (w, holder) = watcher { syncCount.incrementAndGet(); latch.countDown() }
        w.start()
        w.update(setOf(commonDir))

        worktrees.createDirectories()

        assertTrue(latch.await(3, TimeUnit.SECONDS), "create event should trigger sync")
        assertTrue(syncCount.get() >= 1)

        w.dispose()
        holder.shutdown()
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `worktrees subdir delete triggers sync`() {
        val repo = Files.createTempDirectory("wt-delete")
        val commonDir = repo.resolve(".git")
        val worktrees = commonDir.resolve("worktrees")
        val linked = worktrees.resolve("wt1")
        worktrees.createDirectories()
        linked.createDirectories()

        val syncCount = AtomicInteger(0)
        val latch = CountDownLatch(1)
        val (w, holder) = watcher { syncCount.incrementAndGet(); latch.countDown() }
        w.start()
        w.update(setOf(commonDir))

        linked.toFile().deleteRecursively()

        assertTrue(latch.await(3, TimeUnit.SECONDS), "delete event should trigger sync")
        assertTrue(syncCount.get() >= 1)

        w.dispose()
        holder.shutdown()
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `losing worktrees without a child delete event requests sync and watches the parent`() {
        val commonDir = Files.createTempDirectory("wt-last")
        val worktrees = Files.createDirectory(commonDir.resolve("worktrees"))
        val executor = Executors.newCachedThreadPool()
        val targets = mutableListOf<Path>()
        val syncCount = AtomicInteger()
        lateinit var stopped: () -> Unit
        val watcher = WorktreeWatcher(executor, { syncCount.incrementAndGet() }, createWatcher = { path, _, _, onStopped ->
            targets.add(path)
            stopped = onStopped
            {}
        })
        try {
            watcher.start()
            watcher.update(setOf(commonDir))
            val lostWorktrees = stopped
            Files.delete(worktrees)
            lostWorktrees()
            assertEquals(listOf(worktrees, commonDir), targets)
            assertEquals(1, syncCount.get())

            lostWorktrees() // A stale callback must not disturb the new parent watch.
            watcher.dispose()
            stopped()
            assertEquals(1, syncCount.get())
            assertEquals(2, targets.size)
        } finally {
            watcher.dispose()
            executor.shutdownNow()
            commonDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `deleting the last worktree and its metadata directory triggers sync`() {
        val commonDir = Files.createTempDirectory("wt-remove-last")
        val worktrees = Files.createDirectory(commonDir.resolve("worktrees"))
        val last = Files.createDirectory(worktrees.resolve("last"))
        val sync = CountDownLatch(1)
        val (w, holder) = watcher { sync.countDown() }
        try {
            w.start()
            w.update(setOf(commonDir))
            Files.delete(last)
            Files.delete(worktrees)
            assertTrue(sync.await(4, TimeUnit.SECONDS), "must not wait for an unrelated VCS refresh")
        } finally {
            w.dispose()
            holder.shutdown()
            commonDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `registration failure is retried on the next update`() {
        val repo = Files.createTempDirectory("wt-retry")
        val commonDir = repo.resolve(".git").also { it.createDirectories() }
        val executor = Executors.newCachedThreadPool()
        val sync = CountDownLatch(1)
        var attempts = 0
        val watcher = WorktreeWatcher(
            executor,
            { sync.countDown() },
            createWatcher = { directory, watchExecutor, onChange, onStopped ->
                attempts++
                if (attempts == 1) null
                else tryCreateDirectoryWatcher(directory, watchExecutor, onChange, onStopped)
            },
        )

        watcher.start()
        watcher.update(setOf(commonDir))
        watcher.update(setOf(commonDir))
        commonDir.resolve("worktrees").createDirectories()

        assertTrue(sync.await(3, TimeUnit.SECONDS), "watcher should recover after registration failure")
        assertEquals(2, attempts)

        watcher.dispose()
        executor.shutdownNow()
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `worker termination makes entry eligible for re-registration`() {
        val repo = Files.createTempDirectory("wt-recreate")
        val commonDir = repo.resolve(".git").also { it.createDirectories() }
        val executor = Executors.newCachedThreadPool()
        var attempts = 0
        var stopped: (() -> Unit)? = null
        val watcher = WorktreeWatcher(
            executor,
            {},
            createWatcher = { _, _, _, onStopped ->
                attempts++
                stopped = onStopped
                {}
            },
        )

        watcher.start()
        watcher.update(setOf(commonDir))
        stopped!!.invoke()
        watcher.update(setOf(commonDir))

        assertEquals(2, attempts)

        watcher.dispose()
        executor.shutdownNow()
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `existing inactive dir keeps watch, deleted dir watch is removed`() {
        val repo = Files.createTempDirectory("wt-retain")
        val commonDir1 = repo.resolve(".git1").also { it.createDirectories() }
        val commonDir2 = repo.resolve(".git2").also { it.createDirectories() }

        val syncCount = AtomicInteger(0)
        val retained = CountDownLatch(1)
        val (w, holder) = watcher {
            syncCount.incrementAndGet()
            retained.countDown()
        }
        w.start()
        w.update(setOf(commonDir1, commonDir2))
        w.update(setOf(commonDir1)) // commonDir2 不再 active,但目录仍存在 —— 监听保留

        commonDir2.resolve("worktrees").createDirectories()
        assertTrue(retained.await(3, TimeUnit.SECONDS), "existing dir should keep its watch")

        commonDir2.toFile().deleteRecursively()
        w.update(setOf(commonDir1)) // 目录已删除 —— 监听移除
        Thread.sleep(500) // 等待 key 失效触发的 sync 落定
        val settled = syncCount.get()

        commonDir2.createDirectories()
        commonDir2.resolve("worktrees").createDirectories()
        Thread.sleep(500)
        assertEquals(settled, syncCount.get(), "deleted dir watch should be removed")

        w.dispose()
        holder.shutdown()
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `dispose stops watcher`() {
        val repo = Files.createTempDirectory("wt-dispose")
        val commonDir = repo.resolve(".git")
        commonDir.createDirectories()

        val syncCount = AtomicInteger(0)
        val (w, holder) = watcher { syncCount.incrementAndGet() }
        w.start()
        w.update(setOf(commonDir))
        w.dispose()

        // dispose 后事件不再触发 sync
        val linked = commonDir.resolve("worktrees").resolve("wt1")
        commonDir.resolve("worktrees").createDirectories()
        linked.createDirectories()
        Thread.sleep(500)
        assertEquals(0, syncCount.get())

        holder.shutdown()
        repo.toFile().deleteRecursively()
    }
}
