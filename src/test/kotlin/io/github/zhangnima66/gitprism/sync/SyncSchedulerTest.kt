package io.github.zhangnima66.gitprism.sync

import io.github.zhangnima66.gitprism.watch.WorktreeWatchUpdater
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CompletableFuture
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
    fun `manual result survives debounce and retries and arrives after watcher update`() {
        val dirs = setOf(Path.of("/a"))
        val (sched, exec) = setup { SynchronizationOutcome(dirs, true, syncCount.get() == 1) }
        val completed = CompletableFuture<Pair<SynchronizationOutcome, List<Set<Path>>>>()
        try {
            sched.requestSync(5000) { completed.complete(it.getOrThrow() to watcherUpdates.toList()) }
            sched.requestSync(0)
            assertEquals(SynchronizationOutcome(dirs, true, false) to listOf(dirs), completed.get(3, TimeUnit.SECONDS))
            assertEquals(2, syncCount.get())
        } finally {
            sched.dispose()
            exec.shutdownNow()
        }
    }

    @Test
    fun `an earlier in-flight sync cannot complete a later manual request`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val (sched, exec) = setup {
            started.countDown()
            release.await(3, TimeUnit.SECONDS)
            SynchronizationOutcome(emptySet(), syncCount.get() == 2, false)
        }
        val completed = CompletableFuture<SynchronizationOutcome>()
        try {
            sched.requestSync(0)
            assertTrue(started.await(3, TimeUnit.SECONDS))
            sched.requestSync(0) { completed.complete(it.getOrThrow()) }
            release.countDown()
            assertTrue(completed.get(3, TimeUnit.SECONDS).applied)
        } finally {
            release.countDown()
            sched.dispose()
            exec.shutdownNow()
        }
    }

    @Test
    fun `disposing during a manual scan drops the callback`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val (sched, exec) = setup {
            started.countDown()
            release.await(3, TimeUnit.SECONDS)
            SynchronizationOutcome(emptySet(), false, false)
        }
        val completions = AtomicInteger()
        try {
            sched.requestSync(0) { completions.incrementAndGet() }
            assertTrue(started.await(3, TimeUnit.SECONDS))
            sched.dispose()
            release.countDown()
            exec.shutdown()
            assertTrue(exec.awaitTermination(3, TimeUnit.SECONDS))
            assertEquals(0, completions.get())
        } finally {
            release.countDown()
            sched.dispose()
            exec.shutdownNow()
        }
    }

    @Test
    fun `manual result reports exhausted retries without claiming success`() {
        val (sched, exec) = setup(maxRescanAttempts = 0) { error("failed") }
        val completed = CompletableFuture<Result<SynchronizationOutcome>>()
        try {
            sched.requestSync(0) { completed.complete(it) }
            assertEquals("failed", completed.get(3, TimeUnit.SECONDS).exceptionOrNull()?.message)
            assertTrue(watcherUpdates.isEmpty())
        } finally {
            sched.dispose()
            exec.shutdownNow()
        }
    }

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
        maxRescanAttempts: Int = 3,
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
        return SyncScheduler(exec, sync, watcher, 50, maxRescanAttempts) to exec
    }
}
