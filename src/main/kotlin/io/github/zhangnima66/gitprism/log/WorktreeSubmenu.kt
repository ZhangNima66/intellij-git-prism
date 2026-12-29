package io.github.zhangnima66.gitprism.log

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.util.PopupUtil
import com.intellij.ui.ScreenUtil
import com.intellij.ui.popup.PopupDispatcher
import com.intellij.ui.popup.WizardPopup
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.intellij.vcs.git.branch.tree.GitBranchesTreeSingleRepoModel
import com.intellij.vcs.git.repo.GitRepositoryModel
import git4idea.branch.GitBranchType
import git4idea.repo.GitRepositoryManager
import java.awt.Rectangle
import javax.swing.BorderFactory
import javax.swing.JTree
import javax.swing.SwingUtilities
import javax.swing.event.TreeExpansionEvent
import javax.swing.event.TreeExpansionListener
import javax.swing.tree.TreePath

internal fun submenuBounds(child: Rectangle, parentHeight: Int, screen: Rectangle): Rectangle {
    val height = minOf(parentHeight, screen.height)
    val y = child.y.coerceIn(screen.y, screen.y + screen.height - height)
    return Rectangle(child.x, y, child.width, height)
}

internal fun groupExpanded(group: GitBranchType, saved: Boolean?) =
    saved ?: (group == GitBranchType.RECENT || group == GitBranchType.LOCAL)

private const val installed = "gitprism.submenu.installed"
private val GitBranchType.preference get() = "gitprism.submenu.expanded.$name"

private fun later(action: () -> Unit) {
    SwingUtilities.invokeLater { submenu.attempt(action) }
}

// Git4Idea builds actions before it creates the child popup. Only touch the matching
// native tree once it has a window, leaving ordinary branch action menus alone.
internal fun prepareWorktreeSubmenu(project: Project, repository: GitRepositoryModel) {
    later {
        if (project.isDisposed) return@later
        val content = PopupDispatcher.getInstance().component ?: return@later
        val popup = PopupUtil.getPopupContainerFor(content) as? WizardPopup ?: return@later
        val parent = popup.parent ?: return@later
        if (!popup.isVisible || !parent.isVisible) return@later
        val tree = UIUtil.uiTraverser(content).filterIsInstance<JTree>().firstOrNull() ?: return@later
        if (tree.getClientProperty(installed) != null) return@later
        val model = tree.model
        if ((model as? GitBranchesTreeSingleRepoModel)?.repository !== repository) return@later
        val roots = GitRepositoryManager.getInstance(project).repositories.map { it.root }
        if (worktreeStyles(project, roots).keys.none { it.path == repository.root.path }) return@later

        val bounds = submenuBounds(popup.bounds, parent.size.height, ScreenUtil.getScreenRectangle(content))
        styleSubmenu(tree) { popup.setSize(bounds.location, bounds.size) }

        // IDEA queues afterShow() during popup creation. It reveals the current
        // branch, so restore and start listening only after that automatic expansion.
        later {
            if (!project.isDisposed && popup.isVisible && tree.isShowing && tree.model === model) {
                restoreGroups(tree, PropertiesComponent.getInstance(project))
            }
        }
    }
}

internal fun styleSubmenu(tree: JTree, resize: () -> Unit) {
    val gap = JBUI.scale(12)
    val insets = tree.insets
    val border = tree.border
    withRollback({
        tree.border = border
        tree.putClientProperty(installed, null)
    }) {
        tree.border = BorderFactory.createEmptyBorder(gap, insets.left, gap, insets.right)
        resize()
        tree.putClientProperty(installed, true)
    }
}

private fun restoreGroups(tree: JTree, preferences: PropertiesComponent) {
    val model = tree.model
    val root = model.root
    for (i in 0 until model.getChildCount(root)) {
        val group = model.getChild(root, i) as? GitBranchType ?: continue
        val path = TreePath(arrayOf(root, group))
        val saved = preferences.getValue(group.preference) ?: preferences.getValue("worktreelens.submenu.expanded.${group.name}")
        val expanded = groupExpanded(group, saved?.toBooleanStrictOrNull())
        if (expanded) tree.expandPath(path) else tree.collapsePath(path)
    }
    tree.addTreeExpansionListener(object : TreeExpansionListener {
        override fun treeExpanded(event: TreeExpansionEvent) = save(event, true)
        override fun treeCollapsed(event: TreeExpansionEvent) = save(event, false)

        private fun save(event: TreeExpansionEvent, expanded: Boolean) {
            val group = event.path.lastPathComponent as? GitBranchType ?: return
            submenu.attempt { preferences.setValue(group.preference, expanded.toString()) }
        }
    })
}
