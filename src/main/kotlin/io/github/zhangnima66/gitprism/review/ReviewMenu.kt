package io.github.zhangnima66.gitprism.review

import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.ui.PopupHandler
import io.github.zhangnima66.gitprism.log.UiFeature
import io.github.zhangnima66.gitprism.log.withRollback
import java.util.function.Function
import javax.swing.JTree
import javax.swing.SwingUtilities

private val installation = UiFeature("Log merge base menu")
private const val place = "Vcs.Log.Branches.Tree"

// IDEA 263 installs an anonymous PopupHandler per tree. There is no registered group ID.
// Read the captured group only for this place and keep the original listener intact for restoration.
internal fun installReviewMenu(project: Project, tab: Disposable, tree: JTree) {
    installation.attempt {
        val original = tree.mouseListeners.filterIsInstance<PopupHandler>().singleOrNull {
            it.javaClass.enclosingClass == PopupHandler::class.java && it.field("val\$place") == place
        } ?: return
        if (original.field("val\$targetComponent") !== tree || original.field("val\$menuListener") != null) return
        @Suppress("UNCHECKED_CAST")
        val factory = original.field("val\$group") as Function<ActionManager, ActionGroup>
        val group = factory.apply(ActionManager.getInstance())
        if (group.javaClass.name != "git4idea.ui.branch.dashboard.BranchesDashboardActions\$BranchesTreeActionGroup") return
        val service = project.service<ReviewMenus>()
        val replacement = PopupHandler.installPopupMenu(tree, ReviewGroup(group), place)
        fun restore() {
            tree.removeMouseListener(replacement)
            if (original !in tree.mouseListeners) tree.addMouseListener(original)
        }
        withRollback(::restore) {
            tree.removeMouseListener(original)
            service.onClose(tab) {
                if (SwingUtilities.isEventDispatchThread()) restore() else SwingUtilities.invokeLater(::restore)
            }
        }
    }
}

private fun PopupHandler.field(name: String): Any? =
    javaClass.getDeclaredField(name).apply { check(trySetAccessible()) }.get(this)

@Service(Service.Level.PROJECT)
internal class ReviewMenus : Disposable {
    // The Log tab can outlive a dynamically unloaded plugin, and vice versa.
    private val menus = mutableSetOf<Disposable>()

    fun onClose(tab: Disposable, restore: () -> Unit) {
        val menu = object : Disposable {
            override fun dispose() {
                menus.remove(this)
                restore()
            }
        }
        menus.add(menu)
        if (!Disposer.tryRegister(tab, menu)) Disposer.dispose(menu)
    }

    override fun dispose() {
        menus.toList().forEach { Disposer.dispose(it) }
    }
}
