package io.github.zhangnima66.gitprism.ui

import com.intellij.openapi.options.Configurable
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import io.github.zhangnima66.gitprism.branch.MergeTarget
import java.awt.BorderLayout
import java.awt.FlowLayout
import javax.swing.JPanel

internal class GitHintsConfigurable(private val project: Project) : Configurable {
    private val panel by lazy { GitHintsPanel(!project.isDefault) }
    private var initial = GitHintOptions()

    override fun getDisplayName() = "Git 提示"
    override fun createComponent() = panel
    override fun isModified() = panel.options() != initial

    override fun reset() {
        initial = GitHintsSettings.read(project)
        panel.display(initial)
    }

    override fun apply() {
        GitHintsSettings.update(project, panel.options())
        reset()
    }
}

internal class GitHintsPanel(private val forProject: Boolean) : JPanel(VerticalLayout(8)) {
    private val blame = JBCheckBox("在当前行末显示提交作者、时间和摘要（Inline Blame）")
    private val merged = JBCheckBox("标记已合并的本地分支")
    private val defaults = MergeTargetEditor("默认合并基准")
    private val follow = JBCheckBox("当前项目跟随默认设置")
    private val current = MergeTargetEditor("项目合并基准")
    private var hasProjectDraft = false

    init {
        add(JBLabel("所有项目"))
        add(blame)
        add(merged)
        add(JPanel(VerticalLayout(6)).apply {
            border = JBUI.Borders.emptyLeft(20)
            add(defaults)
            add(JBLabel("远程分支缺失时回退到同名本地分支。取消勾选后仅使用本地分支。"))
        })
        if (forProject) {
            add(follow)
            current.border = JBUI.Borders.emptyLeft(20)
            add(current)
        }
        follow.addActionListener {
            if (!follow.isSelected && !hasProjectDraft) {
                current.display(defaults.value())
                hasProjectDraft = true
            }
            current.isVisible = !follow.isSelected
        }
    }

    fun options() = GitHintOptions(
        blame.isSelected, merged.isSelected, defaults.value(),
        if (!forProject || follow.isSelected) null else current.value(),
    )

    fun display(initial: GitHintOptions) {
        blame.isSelected = initial.blame
        merged.isSelected = initial.merged
        defaults.display(initial.defaultBase)
        follow.isSelected = initial.projectBase == null
        hasProjectDraft = !follow.isSelected
        current.isVisible = hasProjectDraft
        initial.projectBase?.let { current.display(it) }
    }
}

private const val CUSTOM = "自定义"

private class MergeTargetEditor(label: String) : JPanel(BorderLayout(0, JBUI.scale(4))) {
    private val choice = ComboBox(arrayOf("master", "main", CUSTOM))
    private val custom = JBTextField().apply {
        columns = 18
        emptyText.text = "例如 develop"
    }
    private val remote = JBCheckBox("优先使用对应的远程分支（origin）")

    init {
        add(JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0)).apply {
            add(JBLabel(label).apply { labelFor = choice })
            add(choice)
            add(custom)
        }, BorderLayout.NORTH)
        add(remote, BorderLayout.CENTER)
        choice.addActionListener { custom.isVisible = choice.selectedItem == CUSTOM }
    }

    fun value(): MergeTarget {
        val branch = if (choice.selectedItem == CUSTOM) custom.text.trim() else choice.selectedItem as String
        return MergeTarget(branch, remote.isSelected)
    }

    fun display(target: MergeTarget) {
        choice.selectedItem = when (target.branch) {
            "master", "main" -> target.branch
            else -> CUSTOM
        }
        custom.isVisible = choice.selectedItem == CUSTOM
        custom.text = if (custom.isVisible) target.branch else ""
        remote.isSelected = target.preferRemote
    }
}
