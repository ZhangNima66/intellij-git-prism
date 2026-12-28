package io.github.zhangnima66.gitprism.service

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.StartupActivity
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vcs.ProjectLevelVcsManager
import com.intellij.openapi.vcs.VcsMappingListener
import com.intellij.openapi.vfs.LocalFileSystem
import io.github.zhangnima66.gitprism.blame.InlineBlameService
import io.github.zhangnima66.gitprism.branch.MergedBranchService
import io.github.zhangnima66.gitprism.git.GitRepositoryScanner
import io.github.zhangnima66.gitprism.git.IntellijGitCommandRunner
import io.github.zhangnima66.gitprism.log.WorktreeRootNames
import io.github.zhangnima66.gitprism.sync.SyncScheduler
import io.github.zhangnima66.gitprism.sync.WorktreeSynchronizationEngine
import io.github.zhangnima66.gitprism.vcs.ProjectLevelGitRootProvider
import io.github.zhangnima66.gitprism.vcs.ProjectLevelVcsMappingStore
import io.github.zhangnima66.gitprism.watch.WorktreeWatcher
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

class GitPrismService(private val project: Project) : Disposable {
    private val logger = Logger.getInstance(GitPrismService::class.java)
    private val lock = Any()
    private var started = false
    private var syncScheduler: SyncScheduler? = null
    private var watcher: WorktreeWatcher? = null
    private var syncExecutor: ScheduledExecutorService? = null
    private var watchExecutor: ExecutorService? = null

    // 抑制自身写入触发的 directoryMappingChanged 回环。
    // 安全前提：setDirectoryMappings 同步投递事件，flag 窗口完整覆盖事件到达。
    @Volatile
    private var applyingMappings = false

    fun start() {
        synchronized(lock) {
            if (started || project.isDisposed) return
            started = true

            val runner = IntellijGitCommandRunner(project)
            val scanner = GitRepositoryScanner(runner) { root, error ->
                logger.warn("Unable to scan git root $root", error)
            }
            val syncExec = Executors.newSingleThreadScheduledExecutor { runnable ->
                Thread(runnable, "git-prism-sync").apply { isDaemon = true }
            }
            val watchExec = Executors.newCachedThreadPool()
            syncExecutor = syncExec
            watchExecutor = watchExec

            val engine = WorktreeSynchronizationEngine(
                mappingStore = ProjectLevelVcsMappingStore(project),
                discoverGitRoots = ProjectLevelGitRootProvider(project)::getRoots,
                scanRepositories = scanner::scan,
                runOnEdt = ::runOnEdt,
                isDisposed = { project.isDisposed || synchronized(lock) { !started } },
                onApplyStateChanged = { applyingMappings = it },
                prepareNewRoot = { LocalFileSystem.getInstance().refreshAndFindFileByNioFile(it) },
            )
            val w = WorktreeWatcher(watchExec, ::scheduleSync)
            watcher = w
            Disposer.register(project, w)
            syncScheduler = SyncScheduler(syncExec, engine::synchronize, w)

            project.messageBus.connect(this).subscribe(
                ProjectLevelVcsManager.VCS_CONFIGURATION_CHANGED,
                VcsMappingListener { if (!applyingMappings) scheduleSync() },
            )
        }

        startWatcherSafely()
        ProjectLevelVcsManager.getInstance(project).runAfterInitialization {
            scheduleSyncNow()
        }

        val names = WorktreeRootNames(project)
        Disposer.register(this, names)
        names.start()
    }

    private fun scheduleSync() {
        if (!isStarted()) return
        syncScheduler?.requestSync()
    }

    private fun scheduleSyncNow() {
        if (!isStarted()) return
        syncScheduler?.requestSync(0)
    }

    private fun isStarted(): Boolean = synchronized(lock) { started }

    private fun startWatcherSafely() {
        try {
            watcher?.start()
        } catch (error: Exception) {
            logger.warn("Failed to start file watcher", error)
        }
    }

    private fun runOnEdt(action: () -> Unit) {
        val app = ApplicationManager.getApplication()
        if (app.isDispatchThread) action() else app.invokeAndWait(action)
    }

    override fun dispose() {
        val sched: SyncScheduler?
        val syncExec: ScheduledExecutorService?
        val watchExec: ExecutorService?
        synchronized(lock) {
            if (!started) return
            started = false
            sched = syncScheduler
            syncScheduler = null
            syncExec = syncExecutor
            syncExecutor = null
            watchExec = watchExecutor
            watchExecutor = null
        }
        sched?.dispose()
        watcher?.dispose()
        syncExec?.shutdownNow()
        watchExec?.shutdownNow()
        applyingMappings = false
        try {
            syncExec?.awaitTermination(2, TimeUnit.SECONDS)
            watchExec?.awaitTermination(2, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
}

class GitPrismStartupActivity : StartupActivity.DumbAware {
    override fun runActivity(project: Project) {
        project.getService(GitPrismService::class.java).start()
        ProjectLevelVcsManager.getInstance(project).runAfterInitialization {
            ApplicationManager.getApplication().invokeLater {
                if (project.isDisposed) return@invokeLater
                project.getService(InlineBlameService::class.java).start()
                project.getService(MergedBranchService::class.java).start()
            }
        }
    }
}
