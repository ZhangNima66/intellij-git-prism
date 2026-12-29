package io.github.zhangnima66.gitprism.service

import com.intellij.ide.plugins.DynamicPluginListener
import com.intellij.ide.plugins.IdeaPluginDescriptor
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectCloseListener
import com.intellij.openapi.startup.StartupActivity
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vcs.ProjectLevelVcsManager
import com.intellij.openapi.vcs.VcsMappingListener
import com.intellij.openapi.vfs.LocalFileSystem
import git4idea.repo.GitRepositoryManager
import io.github.zhangnima66.gitprism.blame.InlineBlameService
import io.github.zhangnima66.gitprism.branch.MergedBranchService
import io.github.zhangnima66.gitprism.diagnostics.WorktreeDiagnosticsDialog
import io.github.zhangnima66.gitprism.diagnostics.worktreeDiagnostics
import io.github.zhangnima66.gitprism.git.GitRepositoryScanner
import io.github.zhangnima66.gitprism.git.GitRootKind
import io.github.zhangnima66.gitprism.git.GitWorktreeRootClassifier
import io.github.zhangnima66.gitprism.git.IntellijGitCommandRunner
import io.github.zhangnima66.gitprism.log.WorktreeRootNames
import io.github.zhangnima66.gitprism.sync.SyncScheduler
import io.github.zhangnima66.gitprism.sync.SynchronizationOutcome
import io.github.zhangnima66.gitprism.sync.WorktreeMappingLifecycle
import io.github.zhangnima66.gitprism.sync.WorktreeSynchronizationEngine
import io.github.zhangnima66.gitprism.vcs.ProjectLevelGitRootProvider
import io.github.zhangnima66.gitprism.vcs.ProjectLevelVcsMappingStore
import io.github.zhangnima66.gitprism.watch.WorktreeWatcher
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService

class GitPrismService(private val project: Project) : Disposable {
    private val logger = Logger.getInstance(GitPrismService::class.java)
    private val lock = Any()
    private var started = false
    private var syncScheduler: SyncScheduler? = null
    private var watcher: WorktreeWatcher? = null
    private var syncExecutor: ScheduledExecutorService? = null
    private var watchExecutor: ExecutorService? = null
    private lateinit var engine: WorktreeSynchronizationEngine
    @Volatile private var vcsReady = false
    @Volatile private var diagnosticsDialog: WorktreeDiagnosticsDialog? = null
    private val mappingStore = ProjectLevelVcsMappingStore(project)
    private val lifecycle = WorktreeMappingLifecycle(mappingStore) {
        GitRepositoryManager.getInstance(project).repositories.mapNotNullTo(mutableSetOf()) { repository ->
            val files = repository.repositoryFiles
            val kind = GitWorktreeRootClassifier.classifyResolved(
                files.worktreeGitDir.toNioPath(), files.commonGitDir.toNioPath(),
            )
            if (kind == GitRootKind.LINKED) repository.root.toNioPath() else null
        }
    }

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

            engine = WorktreeSynchronizationEngine(
                mappingStore = mappingStore,
                discoverGitRoots = ProjectLevelGitRootProvider(project)::getRoots,
                scanRepositories = scanner::scan,
                runOnEdt = ::runOnEdt,
                isDisposed = { project.isDisposed || !isStarted() },
                onApplyStateChanged = { applyingMappings = it },
                prepareNewRoot = { LocalFileSystem.getInstance().refreshAndFindFileByNioFile(it) },
            )
            val w = WorktreeWatcher(watchExec, ::scheduleSync)
            watcher = w
            Disposer.register(this, w)
            syncScheduler = SyncScheduler(syncExec, engine::synchronize, w)

            project.messageBus.connect(this).subscribe(
                ProjectLevelVcsManager.VCS_CONFIGURATION_CHANGED,
                VcsMappingListener { if (!applyingMappings) scheduleSync() },
            )
        }

        listenForShutdown()
        startWatcherSafely()
        ProjectLevelVcsManager.getInstance(project).runAfterInitialization {
            vcsReady = true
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

    private fun isStarted(): Boolean = synchronized(lock) { started && !lifecycle.paused }

    internal fun canDiagnose() = vcsReady && !project.isDisposed && isStarted() && diagnosticsDialog?.busy != true

    /** Invoked on the EDT by the Tools actions and the modeless dialog. */
    internal fun showDiagnostics(resync: Boolean) {
        if (!canDiagnose()) return
        val executor = syncExecutor ?: return
        val scheduler = syncScheduler ?: return
        val dialog = diagnosticsDialog ?: WorktreeDiagnosticsDialog(project, ::showDiagnostics).also {
            diagnosticsDialog = it
            Disposer.register(it.disposable) { diagnosticsDialog = null }
            it.show()
        }
        dialog.begin(resync)

        fun refresh(sync: Result<SynchronizationOutcome>?) {
            if (diagnosticsDialog !== dialog || project.isDisposed) return
            val report = runCatching {
                val preview = checkNotNull(engine.preview()) { "项目正在关闭" }
                worktreeDiagnostics(preview, watcher?.registeredTargets())
            }
            ApplicationManager.getApplication().invokeLater({
                if (!project.isDisposed && diagnosticsDialog === dialog) dialog.finish(sync, report)
            }, ModalityState.nonModal())
        }

        if (resync) scheduler.requestSync(0, ::refresh) else executor.execute { refresh(null) }
    }

    private fun listenForShutdown() {
        val app = ApplicationManager.getApplication()
        val connection = app.messageBus.connect(this)
        connection.subscribe(ProjectCloseListener.TOPIC, object : ProjectCloseListener {
            override fun projectClosingBeforeSave(project: Project) {
                if (project !== this@GitPrismService.project) return
                cleanOnEdt {
                    // If saving fails and the user cancels closing, resume after the modal dialog.
                    app.invokeLater({
                        if (project.isOpen && !project.isDisposed) {
                            lifecycle.closeCancelled()
                            scheduleSyncNow()
                        }
                    }, ModalityState.nonModal())
                    lifecycle.beforeProjectClose()
                }
            }
        })
        connection.subscribe(DynamicPluginListener.TOPIC, object : DynamicPluginListener {
            override fun beforePluginUnload(pluginDescriptor: IdeaPluginDescriptor, isUpdate: Boolean) {
                cleanOnEdt { lifecycle.beforePluginUnload(pluginDescriptor.pluginId.idString, isUpdate) }
            }
        })
    }

    private fun cleanOnEdt(action: () -> Unit) {
        runOnEdt {
            if (project.isDisposed) return@runOnEdt
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn("Could not remove linked worktree mappings before shutdown", e)
            }
        }
    }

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
        val dialog = diagnosticsDialog
        if (dialog != null) {
            val app = ApplicationManager.getApplication()
            val close = { if (!dialog.isDisposed) dialog.doCancelAction() }
            if (app.isDispatchThread) close() else app.invokeLater(close, ModalityState.any())
        }
        watcher?.dispose()
        syncExec?.shutdownNow()
        watchExec?.shutdownNow()
        applyingMappings = false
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
