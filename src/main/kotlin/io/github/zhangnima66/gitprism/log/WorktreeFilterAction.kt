package io.github.zhangnima66.gitprism.log

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.Constraints
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.diagnostic.Logger
import com.intellij.vcs.log.VcsLogBundle
import com.intellij.vcs.log.ui.MainVcsLogUi
import com.intellij.vcs.log.ui.filter.FileFilterModel
import com.intellij.vcs.log.ui.filter.VcsLogClassicFilterUi
import com.intellij.vcs.log.ui.filter.VcsLogPopupComponentAction
import javax.swing.JComponent

internal fun installWorktreeFilters(toolbar: DefaultActionGroup, ui: MainVcsLogUi, column: WorktreeLogColumn) {
    // IDEA 263 exposes the tab's model through a protected getter. Never create a second filter model.
    val filters = ui.filterUi as? VcsLogClassicFilterUi ?: return
    val model = try {
        val getter = VcsLogClassicFilterUi::class.java.getDeclaredMethod("getStructureFilterModel")
        if (!getter.trySetAccessible()) return
        getter.invoke(filters) as? FileFilterModel ?: return
    } catch (e: ReflectiveOperationException) {
        Logger.getInstance(WorktreePathsPopup::class.java).warn("Git Log root filter model unavailable", e)
        return
    }

    fun paths() = WorktreePathsPopup(ui.properties, model, column) { column.styles }

    // The filter group belongs to this tab. Skip the shared Vcs.Log.Toolbar.Internal group.
    val group = toolbar.childActionsOrStubs.firstOrNull() as? DefaultActionGroup
    val title = VcsLogBundle.messagePointer("vcs.log.path.filter.action.text")
    val original = group?.childActionsOrStubs?.singleOrNull {
        it is VcsLogPopupComponentAction && it.templateText == title.get()
    }
    if (original != null) {
        group.replaceAction(original, object : VcsLogPopupComponentAction(title) {
            override fun getTargetComponent(e: AnActionEvent) = ui.toolbar
            override fun createCustomComponent(presentation: Presentation, place: String) = paths().initUi()
        })
    }
    toolbar.add(object : VcsLogPopupComponentAction({ "Worktree" }) {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
        override fun update(e: AnActionEvent) {
            e.presentation.isEnabledAndVisible = !column.lifetime.isDisposed && column.styles.isNotEmpty()
        }
        override fun getTargetComponent(e: AnActionEvent) = ui.toolbar
        override fun createCustomComponent(presentation: Presentation, place: String): JComponent =
            WorktreePopup(ui.logData.project, model, paths()).initUi()
    }, Constraints.FIRST)
}
