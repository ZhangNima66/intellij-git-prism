package io.github.zhangnima66.gitprism.log

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionToolbar
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.ui.UIUtil
import com.intellij.vcs.log.VcsLogFilterCollection
import com.intellij.vcs.log.VcsLogProvider
import com.intellij.vcs.log.data.VcsLogData
import com.intellij.vcs.log.impl.CustomVcsLogUiFactoryProvider
import com.intellij.vcs.log.impl.VcsLogManager
import com.intellij.vcs.log.ui.MainVcsLogUi
import git4idea.GitVcs
import io.github.zhangnima66.gitprism.branch.decorateLogBranches

private val logUi = UiFeature("Git Log worktree styles")
private val filterToolbar = UiFeature("Git Log worktree filters")

/** IDEA takes the first active provider. Delegate to Git4Idea to retain its branch dashboard. */
class WorktreeLogUiProvider(private val project: Project) : CustomVcsLogUiFactoryProvider {
    private fun delegate(providers: Map<VirtualFile, VcsLogProvider>) =
        CustomVcsLogUiFactoryProvider.LOG_CUSTOM_UI_FACTORY_PROVIDER_EP.findFirstSafe(project) {
            it !== this && it.isActive(providers)
        }

    override fun isActive(providers: Map<VirtualFile, VcsLogProvider>): Boolean =
        logUi.attempt { providers.values.any { it.supportedVcs == GitVcs.getKey() } && delegate(providers) != null } == true

    override fun createLogUiFactory(
        logId: String,
        manager: VcsLogManager,
        filters: VcsLogFilterCollection?,
    ): VcsLogManager.VcsLogUiFactory<MainVcsLogUi> {
        val provider = checkNotNull(delegate(manager.dataManager.logProviders))
        val factory = provider.createLogUiFactory(logId, manager, filters)
        return object : VcsLogManager.VcsLogUiFactory<MainVcsLogUi> {
            override fun createLogUi(project: Project, logData: VcsLogData): MainVcsLogUi {
                val ui = factory.createLogUi(project, logData)
                decorateLogBranches(project) { ui.mainComponent }
                val column = logUi.attempt {
                    if (logData.logProviders.values.count { it.supportedVcs == GitVcs.getKey() } < 2) return ui
                    WorktreeLogColumn(ui, logData, manager.colorManager).also { it.install() }
                } ?: return ui
                filterToolbar.attempt {
                    // Only the per-tab toolbar owns both the filters and the shared internal action group.
                    val anchor = ActionManager.getInstance().getAction("Vcs.Log.Toolbar.Internal") ?: return ui
                    val toolbar = UIUtil.uiTraverser(ui.toolbar).asSequence()
                        .filterIsInstance<ActionToolbar>()
                        .mapNotNull { it.actionGroup as? DefaultActionGroup }
                        .firstOrNull { it !== anchor && it.containsAction(anchor) }
                        ?: error("Git Log filter toolbar unavailable")
                    val group = toolbar.childActionsOrStubs.firstOrNull() as? DefaultActionGroup ?: return ui
                    if (group !== anchor) installWorktreeFilters(toolbar, group, ui, column)
                }
                return ui
            }
        }
    }
}
