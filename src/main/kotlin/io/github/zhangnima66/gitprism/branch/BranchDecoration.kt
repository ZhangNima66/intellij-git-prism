@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package io.github.zhangnima66.gitprism.branch

import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.util.PopupUtil
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.popup.PopupDispatcher
import com.intellij.ui.popup.WizardPopup
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.tree.TreeUtil
import com.intellij.vcs.git.branch.popup.GitBranchesPopupStepBase
import com.intellij.vcs.git.branch.tree.GitBranchesTreeModel
import com.intellij.vcs.git.branch.tree.GitBranchesTreeSingleRepoModel
import com.intellij.vcs.log.ui.MainVcsLogUi
import git4idea.GitLocalBranch
import git4idea.ui.branch.dashboard.*
import io.github.zhangnima66.gitprism.log.UiFeature
import io.github.zhangnima66.gitprism.log.withRollback
import io.github.zhangnima66.gitprism.review.installReviewMenu
import java.awt.*
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import javax.swing.JComponent
import javax.swing.JTree
import javax.swing.SwingUtilities
import javax.swing.border.AbstractBorder
import javax.swing.border.Border
import javax.swing.tree.TreeCellRenderer

// Both trees are IDEA 263 implementation details. Keep compatibility failures local to the decoration.
private val dashboard = UiFeature("Git Log branch tree")
private val branchPopup = UiFeature("Git branch popup")
private val marker = UiFeature("merged branch marker")

internal fun decorateLogBranches(project: Project, ui: MainVcsLogUi) {
    dashboard.attempt {
        val tree = UIUtil.uiTraverser(ui.mainComponent).filterIsInstance<BranchesTreeComponent>().firstOrNull() ?: return
        installReviewMenu(project, ui, tree)
        project.service<MergedBranchService>().attach(tree)
    }
}

internal fun decorateBranchPopup(project: Project, roots: List<String>) {
    SwingUtilities.invokeLater {
        if (project.isDisposed) return@invokeLater
        branchPopup.attempt {
            val content = PopupDispatcher.getInstance().component ?: return@attempt
            val popup = PopupUtil.getPopupContainerFor(content) as? WizardPopup ?: return@attempt
            val step = popup.step as? GitBranchesPopupStepBase ?: return@attempt
            if (step.project !== project || !popup.isVisible) return@attempt
            val tree = UIUtil.uiTraverser(content).filterIsInstance<JTree>()
                .firstOrNull { it.model is GitBranchesTreeModel } ?: return@attempt
            project.service<MergedBranchService>().attach(tree, roots)
        }
    }
}

internal class MergeRenderer(
    private val delegate: TreeCellRenderer,
    private val roots: List<String>,
    private val byRoot: Map<String, MergedBranches>,
) : TreeCellRenderer {
    private var marked: SimpleColoredComponent? = null
    private var originalBorder: Border? = null
    private var tooltipOwner: JComponent? = null
    private var originalTooltip: String? = null
    private var unsupported = false

    // IDEA reuses a cell for different branches, folders, tags and separators.
    fun detach(): TreeCellRenderer {
        marked?.border = originalBorder
        tooltipOwner?.toolTipText = originalTooltip
        marked = null
        tooltipOwner = null
        return delegate
    }

    override fun getTreeCellRendererComponent(
        tree: JTree, value: Any?, selected: Boolean, expanded: Boolean, leaf: Boolean, row: Int, focus: Boolean,
    ): Component {
        detach()
        val cell = delegate.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, focus)
        if (unsupported || byRoot.isEmpty() || cell !is JComponent) return cell
        unsupported = marker.attempt {
            val hint = hint(tree, value) ?: return@attempt
            val label = cell as? SimpleColoredComponent
                ?: UIUtil.uiTraverser(cell).filterIsInstance<SimpleColoredComponent>().firstOrNull() ?: return@attempt
            val native = cell.toolTipText
            originalBorder = label.border
            originalTooltip = native
            marked = label
            tooltipOwner = cell
            withRollback({ detach() }) {
                label.border = MergeBorder(originalBorder, selected)
                cell.toolTipText = when {
                    native.isNullOrBlank() -> hint
                    native.contains("</html>") -> native.replace("</html>", "<br>${StringUtil.escapeXmlEntities(hint)}</html>")
                    else -> "$native · $hint"
                }
            }
        } == null
        return cell
    }

    private fun hint(tree: JTree, value: Any?): String? {
        if (roots.isEmpty() && value is BranchTreeNode) {
            val descriptor = value.userObject as? BranchNodeDescriptor.Ref ?: return null
            val branch = descriptor.refInfo as? BranchInfo ?: return null
            if (!branch.isLocalBranch) return null
            val paths = BranchesTreeSelection.getSelectedRepositories(value).map { it.root.path }
            return mergeHint(byRoot, paths, branch.branchName)
        }
        val node = TreeUtil.getUserObject(value)
        if (node is GitBranchesTreeModel.RefUnderRepository) {
            val branch = node.ref as? GitLocalBranch ?: return null
            return mergeHint(byRoot, listOf(node.repository.root.path), branch.name)
        }
        val branch = node as? GitLocalBranch ?: return null
        val repo = (tree.model as? GitBranchesTreeSingleRepoModel)?.repository
        return mergeHint(byRoot, if (repo == null) roots else listOf(repo.root.path), branch.name)
    }
}

// Reserve only trailing space. Keep the native favorite, branch and incoming/outgoing icons.
private class MergeBorder(private val original: Border?, private val selected: Boolean) : AbstractBorder() {
    override fun getBorderInsets(c: Component): Insets {
        val native = original?.getBorderInsets(c) ?: Insets(0, 0, 0, 0)
        return Insets(native.top, native.left, native.bottom, native.right + JBUI.scale(16))
    }

    override fun paintBorder(c: Component, g: Graphics, x: Int, y: Int, width: Int, height: Int) {
        original?.paintBorder(c, g, x, y, width, height)
        val size = JBUI.scale(12)
        val right = minOf(width, c.preferredSize.width)
        val copy = g.create(x + right - size, y + (height - size) / 2, size, size) as Graphics2D
        try {
            copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            copy.scale(size / 12.0, size / 12.0)
            copy.color = if (selected) c.foreground else UIUtil.getContextHelpForeground()
            copy.stroke = BasicStroke(1.2f)
            copy.drawLine(3, 4, 3, 8)
            copy.draw(Path2D.Double().apply {
                moveTo(3.0, 4.0)
                curveTo(3.0, 7.0, 9.0, 5.0, 9.0, 8.0)
            })
            for ((cx, cy) in listOf(3 to 2, 3 to 10, 9 to 10)) {
                copy.draw(Ellipse2D.Double(cx - 1.45, cy - 1.45, 2.9, 2.9))
            }
        } finally {
            copy.dispose()
        }
    }
}
