package io.github.zhangnima66.gitprism.browser

import com.intellij.icons.AllIcons
import com.intellij.ide.impl.ProjectViewSelectInTarget
import com.intellij.ide.projectView.ProjectView
import com.intellij.ide.projectView.impl.AbstractProjectViewPane
import com.intellij.ide.projectView.impl.ProjectViewPane
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.util.ActionCallback
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFileSystemItem
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.ColorIcon
import com.intellij.util.ui.JBUI
import git4idea.repo.GitRepositoryManager
import io.github.zhangnima66.gitprism.log.WorktreePalette
import io.github.zhangnima66.gitprism.log.WorktreeStyle
import io.github.zhangnima66.gitprism.log.branchLabel
import org.jdom.Element
import java.awt.BorderLayout
import javax.swing.*

internal class WorktreePane(project: Project) : AbstractProjectViewPane(project) {
    private val state = BrowserState(project.basePath)
    private var panel: JPanel? = null
    private var selector: ComboBox<VirtualFile>? = null
    private val files get() = myTree as? WorktreeFiles

    override fun getTitle() = "Worktrees"
    override fun getId() = "GitPrism.Worktrees"
    override fun getIcon() = AllIcons.Vcs.Branch
    override fun getWeight() = 17
    override fun isInitiallyVisible() = false

    override fun createComponent(): JComponent {
        panel?.let { return it }
        val combo = ComboBox<VirtualFile>().apply {
            renderer = object : ColoredListCellRenderer<VirtualFile>() {
                override fun customizeCellRenderer(
                    list: JList<out VirtualFile>, value: VirtualFile?, index: Int, selected: Boolean, hasFocus: Boolean,
                ) {
                    val style = state.roots[value ?: return] ?: return
                    icon = ColorIcon(13, WorktreePalette.color(style.slot), false)
                    append(style.name)
                    val repo = GitRepositoryManager.getInstance(myProject).getRepositoryForRootQuick(value) ?: return
                    append("  " + branchLabel(repo.currentBranch?.name, repo.currentRevision), SimpleTextAttributes.GRAYED_ATTRIBUTES)
                }
            }
            addActionListener {
                val root = selectedItem as? VirtualFile ?: return@addActionListener
                if (root != state.selected && root in state.roots) {
                    state.select(root)
                    toolTipText = root.presentableUrl
                    files?.restart()
                }
            }
        }
        selector = combo
        updateSelector()
        val tree = WorktreeFiles(myProject, state) { combo.repaint() }
        myTree = tree
        val refresh = JButton(AllIcons.Actions.Refresh).apply {
            preferredSize = JBUI.size(26)
            isFocusable = false
            isBorderPainted = false
            isContentAreaFilled = false
            toolTipText = "刷新已展开的目录"
            addActionListener { tree.refresh() }
        }
        return JPanel(BorderLayout()).apply {
            add(JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
                border = JBUI.Borders.empty(4, 6)
                add(combo, BorderLayout.CENTER)
                add(refresh, BorderLayout.EAST)
            }, BorderLayout.NORTH)
            add(JBScrollPane(tree), BorderLayout.CENTER)
            panel = this
        }
    }

    private fun updateSelector() {
        val combo = selector ?: return
        combo.model = DefaultComboBoxModel(state.roots.keys.toTypedArray()).also { it.selectedItem = state.selected }
        combo.toolTipText = state.selected?.presentableUrl
    }

    private fun update(roots: Map<VirtualFile, WorktreeStyle>) {
        if (state.roots == roots && state.roots.keys.toList() == roots.keys.toList()) return
        val wasEmpty = state.roots.isEmpty()
        val previous = state.selected
        state.update(roots)
        updateSelector()
        if (previous != state.selected) files?.restart()
        val view = ProjectView.getInstance(myProject)
        if (roots.isEmpty()) {
            if (view.currentProjectViewPane === this) view.changeView(ProjectViewPane.ID)
            view.removeProjectPane(this)
        } else if (wasEmpty) {
            view.addProjectPane(this)
        }
    }

    override fun updateFromRoot(restoreExpandedPaths: Boolean): ActionCallback {
        files?.repaint()
        return ActionCallback.DONE
    }

    override fun createSelectInTarget() = object : ProjectViewSelectInTarget(myProject) {
        override fun getMinorViewId() = id
        override fun toString() = title
        override fun canSelect(item: PsiFileSystemItem): Boolean {
            val root = state.selected ?: return false
            return VfsUtilCore.isAncestor(root, item.virtualFile ?: return false, true)
        }
    }

    override fun select(element: Any?, file: VirtualFile?, requestFocus: Boolean) {
        if (file != null) files?.selectFile(file)
        if (requestFocus) files?.requestFocusInWindow()
    }

    // 原生 pane 默认将展开路径写入 workspace.xml。工作树的展开状态仅在会话内保留。
    override fun writeExternal(element: Element) = Unit
    override fun readExternal(element: Element) = Unit

    override fun dispose() {
        files?.stop()
        super.dispose()
    }

    companion object {
        fun updateRoots(project: Project, roots: Map<VirtualFile, WorktreeStyle>) {
            EP.findExtension(WorktreePane::class.java, project)?.update(roots)
        }
    }
}
