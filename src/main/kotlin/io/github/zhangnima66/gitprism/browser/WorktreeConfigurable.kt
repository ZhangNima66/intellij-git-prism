package io.github.zhangnima66.gitprism.browser

import com.intellij.ide.projectView.ProjectView
import com.intellij.ide.projectView.ProjectViewNode
import com.intellij.ide.projectView.TreeStructureProvider
import com.intellij.ide.projectView.ViewSettings
import com.intellij.ide.projectView.impl.ProjectViewPane
import com.intellij.ide.util.PropertiesComponent
import com.intellij.ide.util.treeView.AbstractTreeNode
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import javax.swing.JPanel

private const val HIDE_CLAUDE = "gitprism.hideClaudeWorktrees"

internal class WorktreeConfigurable(private val project: Project) : Configurable {
    private val options get() = PropertiesComponent.getInstance(project)
    private val hide = JBCheckBox("在 Project 视图中隐藏 .claude/worktrees 目录")

    override fun getDisplayName() = "工作树"
    override fun createComponent() = JPanel(VerticalLayout(8)).apply {
        add(hide)
        add(JBLabel("仅影响当前项目的目录显示。仍可在 Worktrees 视图中浏览已映射的工作树。").apply {
            foreground = JBUI.CurrentTheme.ContextHelp.FOREGROUND
        })
    }

    override fun isModified() = hide.isSelected != options.getBoolean(HIDE_CLAUDE, false)
    override fun reset() { hide.isSelected = options.getBoolean(HIDE_CLAUDE, false) }
    override fun apply() {
        if (!isModified) return
        options.setValue(HIDE_CLAUDE, hide.isSelected, false)
        ProjectView.getInstance(project).getProjectViewPaneById(ProjectViewPane.ID)?.updateFromRoot(true)
    }
}

internal fun hideClaudeFolder(base: String?, path: String, enabled: Boolean) =
    enabled && base != null && path == "$base/.claude/worktrees"

/** 只影响原生 Project 的节点，不改目录映射、排除规则或其他视图。 */
internal class ClaudeFolderFilter : TreeStructureProvider, DumbAware {
    override fun modify(
        parent: AbstractTreeNode<*>,
        children: Collection<AbstractTreeNode<*>>,
        settings: ViewSettings?,
    ): Collection<AbstractTreeNode<*>> {
        val folder = (parent as? ProjectViewNode<*>)?.virtualFile ?: return children
        if (folder.name != ".claude") return children
        val project = parent.project ?: return children
        val enabled = PropertiesComponent.getInstance(project).getBoolean(HIDE_CLAUDE, false)
        if (!enabled) return children
        val pane = project.getServiceIfCreated(ProjectView::class.java)?.getProjectViewPaneById(ProjectViewPane.ID)
        if (settings == null || settings !== pane?.treeStructure) return children
        return children.filterNot {
            val file = (it as? ProjectViewNode<*>)?.virtualFile
            file != null && file.isDirectory && hideClaudeFolder(project.basePath, file.path, enabled)
        }
    }
}
