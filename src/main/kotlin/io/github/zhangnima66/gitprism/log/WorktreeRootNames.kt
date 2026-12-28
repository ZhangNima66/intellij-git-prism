package io.github.zhangnima66.gitprism.log

import com.intellij.dvcs.repo.VcsRepositoryManager
import com.intellij.dvcs.repo.VcsRepositoryMappingListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.ProjectLevelVcsManager
import com.intellij.openapi.vcs.VcsMappingListener
import com.intellij.openapi.vcs.changes.ChangesViewModifier
import com.intellij.util.messages.Topic
import git4idea.GitVcs
import java.util.concurrent.atomic.AtomicBoolean

/** Optional project-local display names. Keep this independent of mapping reconciliation. */
internal class WorktreeRootNames(private val project: Project) : Disposable {
    private val logger = Logger.getInstance(WorktreeRootNames::class.java)
    private val queued = AtomicBoolean()
    private var overlay: RootNameOverlay? = null
    @Volatile private var stopped = false

    fun start() = guarded {
        val connection = project.messageBus.connect(this)
        connection.subscribe(ProjectLevelVcsManager.VCS_CONFIGURATION_CHANGED, VcsMappingListener { schedule() })
        connection.subscribe(VcsRepositoryManager.VCS_REPOSITORY_MAPPING_UPDATED, VcsRepositoryMappingListener { schedule() })
        ProjectLevelVcsManager.getInstance(project).runAfterInitialization { schedule() }
    }

    private fun schedule() {
        if (stopped || !queued.compareAndSet(false, true)) return
        ApplicationManager.getApplication().invokeLater {
            queued.set(false)
            if (!stopped && !project.isDisposed) guarded { refresh() }
        }
    }

    private fun refresh() {
        val vcs = ProjectLevelVcsManager.getInstance(project)
        val roots = vcs.getRootsUnderVcs(GitVcs.getInstance(project))
        val styles = if (roots.size < 2) emptyMap() else worktreeStyles(project, roots.asList())
        ChangesViewModifier.KEY.findExtension(WorktreeChangesView::class.java, project)?.update(styles)
        val aliases = styles.mapValues { it.value.name }
        if (aliases.isEmpty() && overlay == null) return
        val names = overlay ?: RootNameOverlay.open(vcs)?.also { overlay = it }
        if (names == null) {
            stopped = true
            logger.warn("IDEA root name storage unavailable. Keeping native names.")
            return
        }
        if (names.apply(aliases)) {
            if (logger.isDebugEnabled) logger.debug("Updated root names: ${aliases.keys.map { vcs.getShortNameForVcsRoot(it) }}")
            refreshPopup()
        }
    }

    // The Git branch popup keeps a separate repository model, including immutable short names.
    private fun refreshPopup() {
        val type = Class.forName("git4idea.remoteApi.GitRepositoryFrontendSynchronizer", true, GitVcs::class.java.classLoader)
        val topic = type.getField("TOPIC").get(null) as Topic<*>
        type.getMethod("forceSync").invoke(project.messageBus.syncPublisher(topic))
    }

    private inline fun guarded(action: () -> Unit) {
        try {
            action()
        } catch (e: ProcessCanceledException) {
            throw e
        } catch (e: Exception) {
            disable(e)
        } catch (e: LinkageError) {
            disable(e)
        }
    }

    private fun disable(error: Throwable) {
        stopped = true
        overlay?.restore()
        logger.warn("Worktree name enhancement disabled. Keeping native names.", error)
    }

    override fun dispose() {
        stopped = true
        guarded {
            if (overlay?.restore() == true && !project.isDisposed) refreshPopup()
        }
    }
}
