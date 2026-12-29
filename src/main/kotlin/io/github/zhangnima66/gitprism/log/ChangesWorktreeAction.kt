@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package io.github.zhangnima66.gitprism.log

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.KeepPopupOnPerform
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.actionSystem.ex.CustomComponentAction
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.DumbAwareToggleAction
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vcs.changes.ChangesViewModifier
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.ui.CheckboxIcon
import com.intellij.vcs.log.ui.filter.VcsLogPopupComponent
import git4idea.repo.GitRepositoryManager
import javax.swing.JComponent

private val viewKey = Key.create<WorktreeChangesView>("GitPrism.ChangesWorktree")

class ChangesWorktreeAction : DumbAwareAction(), CustomComponentAction {
    override fun getActionUpdateThread() = ActionUpdateThread.EDT

    override fun update(e: AnActionEvent) {
        val view = e.project?.let { ChangesViewModifier.KEY.findExtension(WorktreeChangesView::class.java, it) }
        e.presentation.isEnabledAndVisible = view != null && view.filter.styles.isNotEmpty()
        e.presentation.putClientProperty(viewKey, view)
        e.presentation.setText(view?.filter?.text.orEmpty().ifEmpty { "Worktree" }, false)
    }

    override fun createCustomComponent(presentation: Presentation, place: String): JComponent =
        ChangesWorktreePopup(presentation).initUi()

    override fun updateCustomComponent(component: JComponent, presentation: Presentation) {
        (component as ChangesWorktreePopup).refresh()
    }

    // 窄工具栏把筛选器收进更多菜单时，仍可打开同一组选项。
    override fun actionPerformed(e: AnActionEvent) {
        val view = e.presentation.getClientProperty(viewKey) ?: return
        JBPopupFactory.getInstance().createActionGroupPopup(
            "Worktree", view.actions(), e.dataContext, JBPopupFactory.ActionSelectionAid.SPEEDSEARCH, false,
        ).showInBestPositionFor(e.dataContext)
    }
}

private class ChangesWorktreePopup(private val presentation: Presentation) : VcsLogPopupComponent({ "Worktree" }) {
    private val view get() = presentation.getClientProperty(viewKey)
    private var changed: Runnable? = null
    private var last = view?.filter

    override fun shouldDrawLabel() = DrawLabelMode.WHEN_VALUE_NOT_SET
    override fun getEmptyFilterValue() = ""
    override fun isValueSelected() = view?.filter?.selected != null
    override fun getCurrentText() = StringUtil.shortenTextWithEllipsis(view?.filter?.text.orEmpty(), 18, 4)
    override fun getToolTipText() = view?.filter?.text?.ifEmpty { null }
    override fun installChangeListener(onChange: Runnable) { changed = onChange }
    override fun createResetAction() = Runnable {
        view?.let { it.select(it.filter.reset()) }
        refresh()
    }
    override fun createActionGroup() = view?.actions(::refresh) ?: DefaultActionGroup()

    fun refresh() {
        if (last === view?.filter) return
        last = view?.filter
        changed?.run()
    }
}

private fun WorktreeChangesView.actions(onChange: () -> Unit = {}): DefaultActionGroup {
    val repositories = GitRepositoryManager.getInstance(project)
    return changesWorktreeActions({ filter }, { root ->
        repositories.getRepositoryForRootQuick(root)?.let { branchLabel(it.currentBranch?.name, it.currentRevision) }
    }) {
        select(it)
        onChange()
    }
}

internal fun changesWorktreeActions(
    current: () -> ChangesWorktreeFilter,
    branch: (VirtualFile) -> String?,
    select: (ChangesWorktreeFilter) -> Unit,
) = DefaultActionGroup(current().styles.map { (root, style) ->
    val color = WorktreePalette.color(style.slot)
    object : DumbAwareToggleAction() {
        private val checked = CheckboxIcon.createAndScaleCheckbox(color, true)
        private val unchecked = CheckboxIcon.createAndScaleCheckbox(color, false)

        init {
            templatePresentation.setText(style.name, false)
            templatePresentation.description = root.presentableUrl
            templatePresentation.icon = checked
            templatePresentation.keepPopupOnPerform = KeepPopupOnPerform.Always
            branch(root)?.let {
                templatePresentation.putClientProperty(ActionUtil.SECONDARY_TEXT, it)
                addSynonym { it }
            }
        }

        override fun getActionUpdateThread() = ActionUpdateThread.EDT
        override fun isSelected(e: AnActionEvent) = current().selected?.contains(root) ?: true

        override fun setSelected(e: AnActionEvent, state: Boolean) {
            val input = e.inputEvent
            val only = if (SystemInfo.isMac) input?.isMetaDown == true else input?.isControlDown == true
            if (only || state != isSelected(e)) select(current().toggle(root, only))
        }

        override fun update(e: AnActionEvent) {
            super.update(e)
            e.presentation.icon = if (isSelected(e)) checked else unchecked
            val key = if (SystemInfo.isMac) "⌘" else "Ctrl"
            e.presentation.putClientProperty(ActionUtil.TOOLTIP_TEXT, "$key + 点击只看 ${style.name}")
        }
    }
})
