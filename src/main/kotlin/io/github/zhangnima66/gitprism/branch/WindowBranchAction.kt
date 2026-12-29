@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package io.github.zhangnima66.gitprism.branch

import com.intellij.dvcs.repo.repositoryId
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.AnActionWrapper
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.ex.CustomComponentAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.vcs.git.frontend.widget.GitToolbarWidgetAction
import com.intellij.vcs.git.frontend.widget.GitWidgetStateHolder
import com.intellij.vcs.git.repo.GitRepositoriesHolder
import com.intellij.vcs.git.rpc.GitWidgetState
import git4idea.remoteApi.GitWidgetApiImpl
import git4idea.repo.GitRepository
import git4idea.repo.GitRepositoryIdCache
import git4idea.repo.GitRepositoryManager
import io.github.zhangnima66.gitprism.git.GitRootClassification
import io.github.zhangnima66.gitprism.git.GitRootKind
import io.github.zhangnima66.gitprism.git.GitWorktreeRootClassifier
import io.github.zhangnima66.gitprism.log.UiFeature
import java.nio.file.Path
import javax.swing.JComponent

/** Resolve the window first, including nested checkouts. Never redirect an unrelated repository. */
internal fun windowWorktree(base: Path, selected: Path, roots: List<GitRootClassification>): Path? {
    val window = roots.asSequence().filter { base.startsWith(it.path) }.maxByOrNull { it.path.nameCount } ?: return null
    if (window.path == selected || window.kind == null || window.commonDir == null) return null
    val current = roots.singleOrNull { it.path == selected } ?: return null
    if (current.kind == null || current.commonDir != window.commonDir) return null
    if (current.kind != GitRootKind.LINKED && window.kind != GitRootKind.LINKED) return null
    return window.path
}

private val windowBranch = UiFeature("window branch widget")

/** Keep the original button, shortcuts and popup. Only its per-window presentation changes. */
class WindowBranchAction : AnActionWrapper(GitToolbarWidgetAction()), CustomComponentAction {
    private val widget get() = delegate as GitToolbarWidgetAction

    override fun createCustomComponent(presentation: Presentation, place: String) =
        widget.createCustomComponent(presentation, place)

    override fun updateCustomComponent(component: JComponent, presentation: Presentation) =
        widget.updateCustomComponent(component, presentation)

    override fun update(e: AnActionEvent) {
        val project = e.project
        if (project != null && windowBranch.attempt { updateForWindow(project, e) } == true) return
        widget.update(e)
    }

    private fun updateForWindow(project: Project, e: AnActionEvent): Boolean {
        val native = GitWidgetStateHolder.getInstance(project).state.value as? GitWidgetState.OnRepository ?: return false
        val repo = e.updateSession.compute(this, "Window worktree", ActionUpdateThread.EDT) {
            findWindowRepository(project, native)
        } ?: return false
        val state = NativeBranchWidget.stateFor.invoke(GitWidgetApiImpl, repo) as GitWidgetState.OnRepository
        NativeBranchWidget.render.invoke(widget, state, e)
        e.presentation.putClientProperty(NativeBranchWidget.stateKey, state)
        PropertiesComponent.getInstance(project).setValue("git-widget-placeholder", e.presentation.text)
        return true
    }

    private fun findWindowRepository(project: Project, native: GitWidgetState.OnRepository): GitRepository? {
        val base = project.basePath ?: return null
        val selected = GitRepositoryIdCache.getInstance(project).get(native.repository) ?: return null
        if (selected.root.path == base) return null

        val repos = GitRepositoryManager.getInstance(project).repositories
        if (repos.size < 2) return null
        val roots = repos.map { repo ->
            val files = repo.repositoryFiles
            val common = files.commonGitDir.toNioPath()
            val kind = GitWorktreeRootClassifier.classifyResolved(files.worktreeGitDir.toNioPath(), common)
            GitRootClassification(repo.root.toNioPath(), kind, common)
        }
        val path = windowWorktree(Path.of(base), selected.root.toNioPath(), roots) ?: return null
        val target = repos.singleOrNull { it.root.toNioPath() == path && it.root.isValid && !it.isDisposed }
            ?: return null
        // Until the popup knows this ID it would silently select its first root.
        val holder = GitRepositoriesHolder.getInstance(project)
        val id = target.repositoryId() ?: return null
        if (!holder.initialized || holder.get(id) == null) return null
        return target
    }
}

// IDEA 263 uses the repository ID in this same state when the button opens the popup.
// Ask Git4Idea to build and render the full state, including detached HEAD and sync indicators.
private object NativeBranchWidget {
    // Use the native key itself. A renamed property must never leave the popup on a different root.
    @Suppress("UNCHECKED_CAST")
    val stateKey = Class.forName("com.intellij.vcs.git.frontend.widget.GitToolbarWidgetActionKt")
        .getDeclaredField("GIT_WIDGET_STATE_KEY").apply { check(trySetAccessible()) }
        .get(null) as Key<GitWidgetState>
    val stateFor = GitWidgetApiImpl.Companion::class.java.getDeclaredMethod("getWidgetState", GitRepository::class.java)
        .apply { check(trySetAccessible()) }
    val render = GitToolbarWidgetAction::class.java.getDeclaredMethod(
        "updateOnGitRepo", GitWidgetState.OnRepository::class.java, AnActionEvent::class.java,
    ).apply { check(trySetAccessible()) }
}
