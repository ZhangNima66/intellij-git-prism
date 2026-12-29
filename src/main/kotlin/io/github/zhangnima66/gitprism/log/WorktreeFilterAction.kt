package io.github.zhangnima66.gitprism.log

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.Constraints
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.ex.CustomComponentAction
import com.intellij.vcs.log.VcsLogBundle
import com.intellij.vcs.log.ui.MainVcsLogUi
import com.intellij.vcs.log.ui.filter.FileFilterModel
import com.intellij.vcs.log.ui.filter.VcsLogClassicFilterUi
import com.intellij.vcs.log.ui.filter.VcsLogPopupComponentAction
import java.lang.reflect.Modifier
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingUtilities

private val pathsComponent = UiFeature("Paths component")
private val worktreeComponent = UiFeature("Worktree component")

internal fun installWorktreeFilters(
    toolbar: DefaultActionGroup, group: DefaultActionGroup, ui: MainVcsLogUi, column: WorktreeLogColumn,
) {
    // IDEA 263 exposes the tab's model through a protected getter. Never create a second filter model.
    val filters = ui.filterUi as? VcsLogClassicFilterUi ?: return
    val getter = VcsLogClassicFilterUi::class.java.getDeclaredMethod("getStructureFilterModel")
    if (Modifier.isStatic(getter.modifiers) || getter.returnType != FileFilterModel::class.java || !getter.trySetAccessible()) return
    val model = getter.invoke(filters) as? FileFilterModel ?: return

    val title = VcsLogBundle.messagePointer("vcs.log.path.filter.action.text")
    val original = group.childActionsOrStubs.singleOrNull {
        it is VcsLogPopupComponentAction && it.templateText == title.get()
    } ?: return
    val native = original as? CustomComponentAction ?: return
    val target = ui.toolbar
    val properties = ui.properties
    val project = ui.logData.project
    fun paths() = WorktreePathsPopup(properties, model, column) { column.styles }

    val replacement = object : VcsLogPopupComponentAction(title) {
        override fun getTargetComponent(e: AnActionEvent) = target
        override fun createCustomComponent(presentation: Presentation, place: String): JComponent {
            pathsComponent.attempt { paths().initUi() }?.let { return it }
            // The toolbar is iterating its actions. Replace only our own item after that pass.
            SwingUtilities.invokeLater {
                if (!column.lifetime.isDisposed) pathsComponent.attempt { group.replaceAction(this, original) }
            }
            return native.createCustomComponent(presentation, place)
        }
    }
    val selector = object : VcsLogPopupComponentAction({ "Worktree" }) {
        private var available = true
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
        override fun update(e: AnActionEvent) {
            e.presentation.isEnabledAndVisible = available && !column.lifetime.isDisposed && column.styles.isNotEmpty()
        }
        override fun getTargetComponent(e: AnActionEvent) = target
        override fun createCustomComponent(presentation: Presentation, place: String): JComponent {
            worktreeComponent.attempt { WorktreePopup(project, model, paths()).initUi() }?.let { return it }
            available = false
            presentation.isEnabledAndVisible = false
            SwingUtilities.invokeLater {
                if (!column.lifetime.isDisposed) worktreeComponent.attempt { toolbar.remove(this) }
            }
            return JPanel().apply { isVisible = false }
        }
    }
    installFilterActions(toolbar, group, original, replacement, selector)
}

internal fun installFilterActions(
    toolbar: DefaultActionGroup, group: DefaultActionGroup, original: AnAction, paths: AnAction, selector: AnAction,
) {
    withRollback({
        if (group.containsAction(paths)) group.replaceAction(paths, original)
        if (toolbar.containsAction(selector)) toolbar.remove(selector)
    }) {
        check(group.replaceAction(original, paths)) { "Native Paths action changed" }
        toolbar.add(selector, Constraints.FIRST)
    }
}
