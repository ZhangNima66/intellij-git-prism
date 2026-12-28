package io.github.zhangnima66.gitprism.log

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.ex.CustomComponentAction
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.ui.ColorIcon
import com.intellij.util.ui.FilterComponent
import com.intellij.vcs.log.CommitId
import com.intellij.vcs.log.VcsLogBranchLikeFilter
import com.intellij.vcs.log.VcsLogFilterCollection
import com.intellij.vcs.log.VcsLogRootFilter
import com.intellij.vcs.log.impl.HashImpl
import com.intellij.vcs.log.ui.MainVcsLogUi
import com.intellij.vcs.log.visible.filters.VcsLogFilterObject
import git4idea.repo.GitRepositoryManager
import javax.swing.JComponent

internal class WorktreeFilterAction(
    private val logUi: MainVcsLogUi,
    private val column: WorktreeLogColumn,
) : DumbAwareAction("Worktree"), CustomComponentAction {
    private val project get() = logUi.logData.project
    private val selected get() = logUi.filterUi.filters[VcsLogFilterCollection.ROOT_FILTER]?.roots?.singleOrNull()

    private fun select(root: VirtualFile?) {
        // Read again on click: the branch may have changed since the popup opened.
        val repo = if (root == null) null else GitRepositoryManager.getInstance(project)
            .getRepositoryForRootQuick(root) ?: return
        val filters = logUi.filterUi.filters.withWorktree(root, repo?.currentBranch?.name, repo?.currentRevision)
        logUi.filterUi.setFilters(filters)
    }

    override fun getActionUpdateThread() = ActionUpdateThread.EDT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = !project.isDisposed && choices().isNotEmpty()
    }

    override fun actionPerformed(e: AnActionEvent) {
        createPopup().showInBestPositionFor(e.dataContext)
    }

    override fun createCustomComponent(presentation: Presentation, place: String): JComponent {
        val logger = Logger.getInstance(WorktreeFilterAction::class.java)
        if (logger.isDebugEnabled) logger.debug("Creating Worktree filter for ${choices().size} roots")
        return Popup().initUi()
    }

    private fun choices() = column.styles

    private inner class Popup : FilterComponent({ "Worktree" }) {
        init {
            setShowPopupAction {
                createPopup().showUnderneathOf(this)
            }
        }

        override fun getEmptyFilterValue() = ""
        override fun getCurrentText() = selected?.let { choices()[it]?.name } ?: emptyFilterValue
        override fun isValueSelected() = currentText.isNotEmpty()
        override fun getToolTipText(): String? = selected?.presentableUrl
        override fun installChangeListener(onChange: Runnable) = logUi.filterUi.addFilterListener { onChange.run() }
        override fun createResetAction() = Runnable { select(null) }
    }

    private fun createPopup() = worktreePopup(buildList {
        add(WorktreeRow("All Worktrees"))
        val manager = GitRepositoryManager.getInstance(project)
        for ((root, style) in choices()) {
            val repo = manager.getRepositoryForRootQuick(root) ?: continue
            val branch = branchLabel(repo.currentBranch?.name, repo.currentRevision)
            val icon = ColorIcon(12, WorktreePalette.color(style.slot))
            add(WorktreeRow(style.name, root, branch, icon, selected == root))
        }
    }) { root ->
        if (!column.lifetime.isDisposed && (root == null || (root.isValid && root in choices()))) select(root)
    }
}

internal fun VcsLogFilterCollection.withWorktree(
    root: VirtualFile?,
    branch: String? = null,
    revision: String? = null,
): VcsLogFilterCollection {
    // Only selecting a specific worktree replaces the Branch control (branch, revision or range).
    val retained = filters.filterNot {
        it is VcsLogRootFilter || (root != null && it is VcsLogBranchLikeFilter)
    }.toMutableList()
    if (root != null) {
        retained += VcsLogFilterObject.fromRoot(root)
        when {
            branch != null -> retained += VcsLogFilterObject.fromBranch(branch)
            revision != null -> retained += VcsLogFilterObject.fromCommit(CommitId(HashImpl.build(revision), root))
        }
    }
    return VcsLogFilterObject.collection(*retained.toTypedArray())
}
