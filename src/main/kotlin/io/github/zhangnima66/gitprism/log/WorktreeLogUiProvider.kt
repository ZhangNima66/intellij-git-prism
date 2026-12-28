package io.github.zhangnima66.gitprism.log

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionToolbar
import com.intellij.openapi.actionSystem.Constraints
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.diagnostic.Logger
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

/** IDEA takes the first active provider. Delegate to Git4Idea to retain its branch dashboard. */
class WorktreeLogUiProvider(private val project: Project) : CustomVcsLogUiFactoryProvider {
    private fun delegate(providers: Map<VirtualFile, VcsLogProvider>) =
        CustomVcsLogUiFactoryProvider.LOG_CUSTOM_UI_FACTORY_PROVIDER_EP.findFirstSafe(project) {
            it !== this && it.isActive(providers)
        }

    override fun isActive(providers: Map<VirtualFile, VcsLogProvider>): Boolean =
        providers.values.any { it.supportedVcs == GitVcs.getKey() } && delegate(providers) != null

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
                decorateLogBranches(project, ui.mainComponent)
                if (manager.dataManager.logProviders.values.count { it.supportedVcs == GitVcs.getKey() } < 2) return ui
                // The filter toolbar has a per-tab group containing the internal actions.
                // Never mutate the shared action group or the Swing component hierarchy.
                val anchor = ActionManager.getInstance().getAction("Vcs.Log.Toolbar.Internal") ?: return ui
                val group = UIUtil.uiTraverser(ui.toolbar).asSequence()
                    .filterIsInstance<ActionToolbar>()
                    .mapNotNull { it.actionGroup as? DefaultActionGroup }
                    .firstOrNull { it.containsAction(anchor) }
                if (group != null) {
                    val column = WorktreeLogColumn(ui, logData, manager.colorManager)
                    column.install()
                    group.add(WorktreeFilterAction(ui, column), Constraints.FIRST)
                } else {
                    Logger.getInstance(WorktreeLogUiProvider::class.java).warn("Git Log filter toolbar unavailable")
                }
                return ui
            }
        }
    }
}
