package io.github.zhangnima66.gitprism.sync

import com.intellij.openapi.diagnostic.Logger
import io.github.zhangnima66.gitprism.watch.WorktreeWatchUpdater
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

private typealias SyncCompletion = (Result<SynchronizationOutcome>) -> Unit

class SyncScheduler(
    private val scheduler: ScheduledExecutorService,
    private val synchronize: () -> SynchronizationOutcome,
    private val watcher: WorktreeWatchUpdater,
    private val debounceMillis: Long = 500,
    private val maxRescanAttempts: Int = 3,
) {
    private val logger = Logger.getInstance(SyncScheduler::class.java)
    private val lock = Any()
    private var pending: ScheduledFuture<*>? = null
    private val pendingCompletions = mutableListOf<SyncCompletion>()
    private var rescanCount = 0
    private var disposed = false

    fun requestSync(delayMillis: Long = debounceMillis, onComplete: SyncCompletion? = null) {
        enqueue(delayMillis, listOfNotNull(onComplete))
    }

    private fun enqueue(delayMillis: Long, completions: List<SyncCompletion>) {
        synchronized(lock) {
            if (disposed) return
            pendingCompletions += completions
            pending?.cancel(false)
            pending = scheduler.schedule(::syncNow, delayMillis, TimeUnit.MILLISECONDS)
        }
    }

    fun syncNow() {
        // A request arriving during a scan belongs to the next scan, even across retries.
        val completions = synchronized(lock) {
            if (disposed) return
            pending = null
            pendingCompletions.toList().also { pendingCompletions.clear() }
        }
        val outcome = try {
            synchronize()
        } catch (error: Exception) {
            logger.warn("Sync failed", error)
            if (rescanCount < maxRescanAttempts) {
                rescanCount++
                // 指数退避：1s、2s、4s(maxRescanAttempts = 3)
                enqueue(1000L * (1L shl (rescanCount - 1)), completions)
            } else {
                logger.warn("Sync failed after $maxRescanAttempts attempts, keeping watcher state intact")
                rescanCount = 0
                complete(completions, Result.failure(error))
            }
            return
        }
        if (outcome.rescanRequired && rescanCount < maxRescanAttempts) {
            rescanCount++
            enqueue(0, completions)
        } else {
            if (outcome.rescanRequired) {
                logger.warn("Rescan limit reached ($maxRescanAttempts attempts), applying best-effort update")
            }
            rescanCount = 0
            if (outcome.applied) logger.debug("Mappings updated")
            try {
                watcher.update(outcome.commonDirs)
            } catch (error: Exception) {
                logger.warn("Watcher update failed", error)
                complete(completions, Result.failure(error))
                return
            }
            complete(completions, Result.success(outcome))
        }
    }

    private fun complete(completions: List<SyncCompletion>, result: Result<SynchronizationOutcome>) {
        if (synchronized(lock) { disposed }) return
        completions.forEach { it(result) }
    }

    fun dispose() {
        synchronized(lock) {
            disposed = true
            pending?.cancel(false)
            pending = null
            pendingCompletions.clear()
        }
    }
}
