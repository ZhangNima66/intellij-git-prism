package io.github.zhangnima66.gitprism.sync

import com.intellij.openapi.diagnostic.Logger
import io.github.zhangnima66.gitprism.watch.WorktreeWatchUpdater
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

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
    private var rescanCount = 0
    private var disposed = false

    fun requestSync(delayMillis: Long = debounceMillis) {
        synchronized(lock) {
            if (disposed) return
            pending?.cancel(false)
            pending = scheduler.schedule(::syncNow, delayMillis, TimeUnit.MILLISECONDS)
        }
    }

    fun syncNow() {
        synchronized(lock) {
            if (disposed) return
            pending = null
        }
        val outcome = try {
            synchronize()
        } catch (error: Exception) {
            logger.warn("Sync failed", error)
            if (rescanCount < maxRescanAttempts) {
                rescanCount++
                // 指数退避：1s、2s、4s(maxRescanAttempts = 3)
                requestSync(1000L * (1L shl (rescanCount - 1)))
            } else {
                logger.warn("Sync failed after $maxRescanAttempts attempts, keeping watcher state intact")
                rescanCount = 0
            }
            return
        }
        if (outcome.rescanRequired && rescanCount < maxRescanAttempts) {
            rescanCount++
            requestSync(0)
        } else {
            if (outcome.rescanRequired) {
                logger.warn("Rescan limit reached ($maxRescanAttempts attempts), applying best-effort update")
            }
            rescanCount = 0
            if (outcome.applied) logger.debug("Mappings updated")
            watcher.update(outcome.commonDirs)
        }
    }

    fun dispose() {
        synchronized(lock) {
            disposed = true
            pending?.cancel(false)
            pending = null
        }
    }
}
