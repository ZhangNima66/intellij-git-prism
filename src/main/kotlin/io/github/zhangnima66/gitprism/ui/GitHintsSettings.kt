package io.github.zhangnima66.gitprism.ui

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import io.github.zhangnima66.gitprism.blame.InlineBlameService
import io.github.zhangnima66.gitprism.branch.MergeTarget
import io.github.zhangnima66.gitprism.branch.MergedBranchService

private const val BLAME = "inlineBlame"
private const val MERGED = "mergedBranches"
private const val BASE = "gitprism.mergeBase"
private const val REMOTE = "gitprism.preferRemote"

private fun enabled(key: String, get: (String) -> String?): Boolean =
    (get("gitprism.$key") ?: get("worktreelens.$key"))?.toBoolean() ?: true

internal data class GitHintOptions(
    val blame: Boolean = true,
    val merged: Boolean = true,
    val defaultBase: MergeTarget = MergeTarget(),
    val projectBase: MergeTarget? = null,
) {
    val activeBase: MergeTarget? get() = if (merged) projectBase ?: defaultBase else null

    fun save(setApp: (String, String) -> Unit, setProject: (String, String?) -> Unit) {
        fun validate(label: String, target: MergeTarget) {
            if (!target.isValid()) {
                throw ConfigurationException("${label}无效。请输入分支名（如 develop 或 release/1.0），不含 origin/ 或 refs/ 前缀。")
            }
        }
        validate("默认合并基准", defaultBase)
        if (projectBase != null) validate("当前项目的合并基准", projectBase)

        setApp("gitprism.$BLAME", blame.toString())
        setApp("gitprism.$MERGED", merged.toString())
        setApp(BASE, defaultBase.branch)
        setApp(REMOTE, defaultBase.preferRemote.toString())
        // Absence means follow the defaults, even if an explicit override used to match them.
        setProject(BASE, projectBase?.branch)
        setProject(REMOTE, projectBase?.preferRemote?.toString())
    }

    companion object {
        fun read(app: (String) -> String?, project: (String) -> String?): GitHintOptions {
            fun base(get: (String) -> String?): MergeTarget? {
                val branch = get(BASE) ?: return null
                return MergeTarget(branch, get(REMOTE)?.toBooleanStrictOrNull() ?: true).takeIf { it.isValid() }
            }
            return GitHintOptions(enabled(BLAME, app), enabled(MERGED, app), base(app) ?: MergeTarget(), base(project))
        }
    }
}

internal object GitHintsSettings {
    val blame get() = enabled(BLAME, PropertiesComponent.getInstance()::getValue)

    fun read(project: Project): GitHintOptions {
        val local = if (project.isDefault) null else PropertiesComponent.getInstance(project)
        return GitHintOptions.read(PropertiesComponent.getInstance()::getValue) { local?.getValue(it) }
    }

    fun update(project: Project, options: GitHintOptions) {
        val local = if (project.isDefault) null else PropertiesComponent.getInstance(project)
        options.save(PropertiesComponent.getInstance()::setValue) { key, value ->
            if (value == null) local?.unsetValue(key) else local?.setValue(key, value)
        }
        for (open in ProjectManager.getInstance().openProjects) {
            open.getServiceIfCreated(InlineBlameService::class.java)?.configure()
            open.getServiceIfCreated(MergedBranchService::class.java)?.configure()
        }
    }
}
