package io.github.zhangnima66.gitprism.ui

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.project.ProjectManager
import com.intellij.ui.components.JBCheckBox
import com.intellij.util.ui.JBUI
import io.github.zhangnima66.gitprism.blame.InlineBlameService
import io.github.zhangnima66.gitprism.branch.MergedBranchService
import java.awt.BorderLayout
import java.awt.GridLayout
import javax.swing.JPanel

internal object GitHintsSettings {
    private const val BLAME = "inlineBlame"
    private const val MERGED = "mergedBranches"
    val blame get() = enabled(BLAME)
    val merged get() = enabled(MERGED)

    private fun enabled(key: String): Boolean {
        val settings = PropertiesComponent.getInstance()
        return settings.getValue("gitprism.$key")?.toBoolean() ?: settings.getBoolean("worktreelens.$key", true)
    }

    fun update(showBlame: Boolean, showMerged: Boolean) {
        val settings = PropertiesComponent.getInstance()
        settings.setValue("gitprism.$BLAME", showBlame.toString())
        settings.setValue("gitprism.$MERGED", showMerged.toString())
        for (project in ProjectManager.getInstance().openProjects) {
            project.getServiceIfCreated(InlineBlameService::class.java)?.configure()
            project.getServiceIfCreated(MergedBranchService::class.java)?.configure()
        }
    }
}

internal class GitHintsConfigurable : Configurable {
    private val blame = JBCheckBox("在当前行末显示提交作者、时间和摘要（Inline Blame）")
    private val merged = JBCheckBox("标记已合并到 origin/master 的本地分支（无此引用时使用 master）")

    override fun getDisplayName() = "Git 提示"

    override fun createComponent() = JPanel(BorderLayout()).apply {
        add(JPanel(GridLayout(0, 1, 0, JBUI.scale(6))).apply {
            add(blame)
            add(merged)
        }, BorderLayout.NORTH)
    }

    override fun isModified() = blame.isSelected != GitHintsSettings.blame || merged.isSelected != GitHintsSettings.merged

    override fun reset() {
        blame.isSelected = GitHintsSettings.blame
        merged.isSelected = GitHintsSettings.merged
    }

    override fun apply() = GitHintsSettings.update(blame.isSelected, merged.isSelected)
}
