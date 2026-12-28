@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package io.github.zhangnima66.gitprism.log

import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.vcs.log.VcsLogFilterCollection
import com.intellij.vcs.log.impl.MainVcsLogUiProperties
import com.intellij.vcs.log.ui.VcsLogColorManager
import com.intellij.vcs.log.ui.filter.FileFilterModel
import com.intellij.vcs.log.ui.filter.StructureFilterPopupComponent
import com.intellij.vcs.log.ui.filter.VcsLogPopupComponent
import git4idea.repo.GitRepositoryManager

/** Reuse IDEA's checkbox icons, modifier clicks, path handling and explicit empty root set. */
internal class WorktreePathsPopup(
    properties: MainVcsLogUiProperties,
    private val model: FileFilterModel,
    colors: VcsLogColorManager,
    private val styles: () -> Map<VirtualFile, WorktreeStyle>,
) : StructureFilterPopupComponent(properties, model, colors) {
    public override fun createActionGroup(): ActionGroup {
        val group = super.createActionGroup()
        if (styles().isNotEmpty()) decorateRoots(group) { null }
        return group
    }

    fun rootActions(branch: (VirtualFile) -> String?): ActionGroup {
        val group = super.createActionGroup()
        return decorateRoots(group, branch) ?: group
    }

    private fun decorateRoots(group: ActionGroup, branch: (VirtualFile) -> String?): DefaultActionGroup? {
        // Each popup builds fresh actions. Their descriptions carry the full path, even for duplicate basenames.
        val byUrl = model.roots.associateBy { it.presentableUrl }
        val roots = (group as? DefaultActionGroup)?.childActionsOrStubs?.filterIsInstance<DefaultActionGroup>()
            ?.singleOrNull { section ->
                section.childrenCount > 0 && section.childActionsOrStubs.all {
                    it is ToggleAction && it.templatePresentation.description in byUrl
                }
            } ?: return null
        val entries = roots.childActionsOrStubs.map { action ->
            byUrl.getValue(action.templatePresentation.description!!) to action
        }.toMutableList()
        val current = styles()
        orderWorktrees(entries, current) { it.first }
        for ((root, action) in entries) {
            val name = current[root]?.name ?: continue
            action.templatePresentation.setText(name, false)
            branch(root)?.let { label ->
                action.templatePresentation.putClientProperty(ActionUtil.SECONDARY_TEXT, label)
                action.addSynonym { label }
            }
        }
        val ordered = DefaultActionGroup(entries.map { it.second })
        group.replaceAction(roots, ordered)
        return ordered
    }

    public override fun getText(filter: VcsLogFilterCollection): String {
        val roots = filter[VcsLogFilterCollection.ROOT_FILTER]?.roots ?: return super.getText(filter)
        if (filter[VcsLogFilterCollection.STRUCTURE_FILTER] != null || roots.isEmpty() || roots.size == model.roots.size) {
            return super.getText(filter)
        }
        val first = styles().entries.firstOrNull { it.key in roots } ?: return super.getText(filter)
        return if (roots.size == 1) first.value.name else "${first.value.name} +${roots.size - 1}"
    }
}

internal class WorktreePopup(
    private val project: Project,
    private val model: FileFilterModel,
    private val paths: WorktreePathsPopup,
) : VcsLogPopupComponent({ "Worktree" }) {
    override fun getEmptyFilterValue() = ""
    override fun isValueSelected() = model.rootFilter != null
    override fun getCurrentText() = if (isValueSelected) paths.currentText else emptyFilterValue
    override fun getToolTipText() = if (isValueSelected) paths.toolTipText else null
    override fun installChangeListener(onChange: Runnable) = model.addSetFilterListener(onChange)
    override fun createResetAction() = Runnable { model.rootFilter = null }

    override fun createActionGroup(): ActionGroup {
        val manager = GitRepositoryManager.getInstance(project)
        return paths.rootActions { root ->
            manager.getRepositoryForRootQuick(root)?.let { branchLabel(it.currentBranch?.name, it.currentRevision) }
        }
    }
}
