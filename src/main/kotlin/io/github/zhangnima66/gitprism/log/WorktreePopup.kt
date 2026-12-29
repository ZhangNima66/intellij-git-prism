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

private val rootLabels = UiFeature("Git Log root labels")
private val branchLabels = UiFeature("worktree branch labels")

/** Reuse IDEA's checkbox icons, modifier clicks, path handling and explicit empty root set. */
internal class WorktreePathsPopup(
    properties: MainVcsLogUiProperties,
    private val model: FileFilterModel,
    colors: VcsLogColorManager,
    private val styles: () -> Map<VirtualFile, WorktreeStyle>,
) : StructureFilterPopupComponent(properties, model, colors) {
    public override fun createActionGroup(): ActionGroup {
        val group = super.createActionGroup()
        return rootLabels.attempt {
            if (styles().isNotEmpty()) decorateRoots(group) { null }
            group
        } ?: super.createActionGroup() // Discard any partially relabeled actions.
    }

    fun rootActions(branch: (VirtualFile) -> String?): ActionGroup {
        val group = super.createActionGroup()
        return rootLabels.attempt { decorateRoots(group, branch) ?: group } ?: super.createActionGroup()
    }

    private fun decorateRoots(group: ActionGroup, branch: (VirtualFile) -> String?): DefaultActionGroup? {
        // Each popup builds fresh actions. Their descriptions carry the full path, even for duplicate basenames.
        val byUrl = model.roots.associateBy { it.presentableUrl }
        if (byUrl.isEmpty() || byUrl.size != model.roots.size) return null
        val roots = (group as? DefaultActionGroup)?.childActionsOrStubs?.filterIsInstance<DefaultActionGroup>()
            ?.singleOrNull { section ->
                val actions = section.childActionsOrStubs
                actions.size == byUrl.size && actions.all { it is ToggleAction } &&
                    actions.map { it.templatePresentation.description }.toSet() == byUrl.keys
            } ?: return null
        val entries = roots.childActionsOrStubs.map { action ->
            byUrl.getValue(action.templatePresentation.description!!) to action
        }.toMutableList()
        val current = styles()
        orderWorktrees(entries, current) { it.first }
        val labels = branchLabels.attempt { current.keys.associateWith(branch) }.orEmpty()
        for ((root, action) in entries) {
            val name = current[root]?.name ?: continue
            action.templatePresentation.setText(name, false)
            labels[root]?.let { label ->
                action.templatePresentation.putClientProperty(ActionUtil.SECONDARY_TEXT, label)
                action.addSynonym { label }
            }
        }
        val ordered = DefaultActionGroup(entries.map { it.second })
        check(group.replaceAction(roots, ordered)) { "Native Roots group changed" }
        return ordered
    }

    public override fun getText(filter: VcsLogFilterCollection): String {
        return rootLabels.attempt {
            val roots = filter[VcsLogFilterCollection.ROOT_FILTER]?.roots ?: return@attempt null
            if (filter[VcsLogFilterCollection.STRUCTURE_FILTER] != null || roots.isEmpty() || roots.size == model.roots.size) {
                return@attempt null
            }
            val first = styles().entries.firstOrNull { it.key in roots } ?: return@attempt null
            if (roots.size == 1) first.value.name else "${first.value.name} +${roots.size - 1}"
        } ?: super.getText(filter)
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
        return paths.rootActions { root ->
            GitRepositoryManager.getInstance(project).getRepositoryForRootQuick(root)?.let {
                branchLabel(it.currentBranch?.name, it.currentRevision)
            }
        }
    }
}
