package io.github.zhangnima66.gitprism.sync

import io.github.zhangnima66.gitprism.watch.WorktreeWatchUpdater
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SyncSchedulerTest {
    private var syncCount = AtomicInteger(0)
    private var watcherUpdates = mutableListOf<Set<Path>>()
    private var syncLatch: CountDownLatch? = null

    @Test
    fun `debounce coalesces multiple requests`() {
        syncLatch = CountDownLatch(1)
        val (sched, exec) = setup()
        sched.requestSync()
        sched.requestSync()
        sched.requestSync()
        assertTrue(syncLatch!!.await(1, TimeUnit.SECONDS))
        sched.dispose()
        exec.shutdownNow()
        assertEquals(1, syncCount.get())
    }

    @Test
    fun `syncNow runs immediately`() {
        val (sched, exec) = setup()
        sched.syncNow()
        sched.dispose()
        exec.shutdownNow()
        assertEquals(1, syncCount.get())
    }

    @Test
    fun `rescan triggers immediate retry`() {
        syncLatch = CountDownLatch(2)
        var calls = 0
        val (sched, exec) = setup {
            calls++
            if (calls == 1) SynchronizationOutcome(emptySet(), false, true)
            else SynchronizationOutcome(emptySet(), false, false)
        }
        sched.syncNow()
        assertTrue(syncLatch!!.await(1, TimeUnit.SECONDS))
        sched.dispose()
        exec.shutdownNow()
        assertTrue(syncCount.get() >= 2)
    }

    @Test
    fun `success pushes common dirs to watcher`() {
        val dirs = setOf(Path.of("/a"))
        val (sched, exec) = setup { SynchronizationOutcome(dirs, true, false) }
        sched.syncNow()
        sched.dispose()
        exec.shutdownNow()
        assertEquals(1, watcherUpdates.size)
        assertEquals(dirs, watcherUpdates[0])
    }

    @Test
    fun `dispose cancels pending sync`() {
        val (sched, exec) = setup()
        sched.requestSync(5000)
        sched.dispose()
        exec.shutdownNow()
        assertEquals(0, syncCount.get())
    }

    @Test
    fun `sync exception is caught and logged`() {
        val (sched, exec) = setup { throw RuntimeException("boom") }
        sched.syncNow() // should not propagate the exception
        sched.dispose()
        exec.shutdownNow()
        assertEquals(1, syncCount.get())
    }

    private fun setup(
        outcome: () -> SynchronizationOutcome = { SynchronizationOutcome(emptySet(), false, false) },
    ): Pair<SyncScheduler, java.util.concurrent.ScheduledExecutorService> {
        syncCount = AtomicInteger(0)
        watcherUpdates = mutableListOf()
        val exec = Executors.newSingleThreadScheduledExecutor()
        val sync = {
            syncCount.incrementAndGet()
            syncLatch?.countDown()
            outcome()
        }
        val watcher = object : WorktreeWatchUpdater {
            override fun update(activeCommonDirs: Set<Path>) {
                watcherUpdates.add(activeCommonDirs)
            }
            override fun start() {}
        }
        return SyncScheduler(exec, sync, watcher, 50) to exec
    }
}
