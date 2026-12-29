package io.github.zhangnima66.gitprism.log

import com.intellij.dvcs.repo.VcsRepositoryManager
import com.intellij.dvcs.repo.VcsRepositoryMappingListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.ProjectLevelVcsManager
import com.intellij.openapi.vcs.VcsMappingListener
import com.intellij.openapi.vcs.changes.ChangesViewModifier
import com.intellij.util.messages.Topic
import git4idea.GitVcs
import io.github.zhangnima66.gitprism.browser.WorktreePane
import java.util.concurrent.atomic.AtomicBoolean

private val rootStyles = UiFeature("worktree style updates")
private val rootNames = UiFeature("worktree root names")
private val browser = UiFeature("Worktrees project view")

/** Optional project-local display names. Keep this independent of mapping reconciliation. */
internal class WorktreeRootNames(private val project: Project) : Disposable {
    private val queued = AtomicBoolean()
    private var overlay: RootNameOverlay? = null
    private var aliasesUnavailable = false
    private var browserVisible = false
    @Volatile private var stopped = false

    fun start() {
        rootStyles.attempt {
            val connection = project.messageBus.connect(this)
            withRollback(connection::disconnect) {
                connection.subscribe(ProjectLevelVcsManager.VCS_CONFIGURATION_CHANGED, VcsMappingListener { schedule() })
                connection.subscribe(VcsRepositoryManager.VCS_REPOSITORY_MAPPING_UPDATED, VcsRepositoryMappingListener { schedule() })
                ProjectLevelVcsManager.getInstance(project).runAfterInitialization { schedule() }
            }
        }
    }

    private fun schedule() {
        if (stopped || !queued.compareAndSet(false, true)) return
        ApplicationManager.getApplication().invokeLater {
            queued.set(false)
            if (!stopped && !project.isDisposed) refresh()
        }
    }

    private fun refresh() {
        val styles = rootStyles.attempt {
            val vcs = ProjectLevelVcsManager.getInstance(project)
            val roots = vcs.getRootsUnderVcs(GitVcs.getInstance(project))
            if (roots.size < 2) emptyMap() else worktreeStyles(project, roots.asList())
        }.orEmpty()
        changesView.attempt {
            ChangesViewModifier.KEY.findExtension(WorktreeChangesView::class.java, project)?.update(styles)
        }
        if (styles.isNotEmpty() || browserVisible) {
            browser.attempt {
                WorktreePane.updateRoots(project, styles)
                browserVisible = styles.isNotEmpty()
            }
        }
        if (aliasesUnavailable || (styles.isEmpty() && overlay == null)) return
        aliasesUnavailable = rootNames.attempt {
            val names = overlay ?: RootNameOverlay.open(ProjectLevelVcsManager.getInstance(project))
                ?.also { overlay = it } ?: error("IDEA root name storage unavailable")
            names.update(styles.mapValues { it.value.name }, ::refreshPopup)
        } == null
    }

    // The Git branch popup keeps a separate repository model, including immutable short names.
    private fun refreshPopup() {
        val type = Class.forName("git4idea.remoteApi.GitRepositoryFrontendSynchronizer", true, GitVcs::class.java.classLoader)
        val topic = type.getField("TOPIC").get(null) as Topic<*>
        type.getMethod("forceSync").invoke(project.messageBus.syncPublisher(topic))
    }

    override fun dispose() {
        stopped = true
        rootNames.attempt {
            if (overlay?.restore() == true && !project.isDisposed) refreshPopup()
        }
    }
}
