package io.github.zhangnima66.gitprism.log

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataKey
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.vcs.git.repo.GitRepositoryModel
import git4idea.GitWorkingTree
import git4idea.repo.GitRepositoryManager
import io.github.zhangnima66.gitprism.branch.decorateBranchPopup
import java.nio.file.Path

internal fun openTarget(root: Path, trees: Collection<GitWorkingTree>) = trees.singleOrNull {
    !it.isCurrent && !it.isPrunable && it.path.path == root.toString()
}

class OpenWorktreeAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.EDT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = false
        if (e.place != popupPlace) return
        val project = e.project ?: return
        val repositories = e.getData(affected) ?: return
        decorateBranchPopup(project, repositories.map { it.root.path })
        if (repositories.size > 1) {
            prepareBranchPopup(project, repositories)
        } else {
            repositories.singleOrNull()?.takeIf { it == e.getData(selectedRepo) }?.let {
                prepareWorktreeSubmenu(project, it)
            }
            e.presentation.isEnabledAndVisible = target(e, project) != null
        }
    }

    private fun target(e: AnActionEvent, project: Project): GitWorkingTree? {
        val selected = e.getData(selectedRepo) ?: return null
        if (e.getData(affected)?.singleOrNull() != selected) return null
        val base = project.basePath?.let { Path.of(it) } ?: return null
        val repos = GitRepositoryManager.getInstance(project).repositories
        val current = repos.filter { base.startsWith(it.root.toNioPath()) }.maxByOrNull { it.root.path.length } ?: return null
        val other = repos.singleOrNull { it.root.isValid && it.root.path == selected.root.path } ?: return null
        if (current == other || current.repositoryFiles.commonGitDir != other.repositoryFiles.commonGitDir) return null
        return openTarget(other.root.toNioPath(), current.workingTreeHolder.getWorkingTrees())
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val tree = target(e, project) ?: return
        val action = ActionManager.getInstance().getAction("Git.WorkingTrees.Open") ?: return
        val context = SimpleDataContext.getSimpleContext(selectedTrees, listOf(tree), e.dataContext)
        ActionUtil.performAction(action, e.withDataContext(context))
    }

    private fun prepareBranchPopup(project: Project, repositories: List<GitRepositoryModel>) {
        val roots = GitRepositoryManager.getInstance(project).repositories.map { it.root }
        val styles = worktreeStyles(project, roots).mapKeys { it.key.toNioPath() }
        if (styles.isEmpty()) return
        project.getService(BranchPopupColors::class.java).apply(repositories, styles)
        // IDEA 263 passes getAll()'s fresh ArrayList to the popup, before building the tree.
        // Do not write into shared/immutable lists from other action contexts or future versions.
        if (repositories is ArrayList<GitRepositoryModel>) {
            orderWorktrees(repositories, styles) { Path.of(it.root.path) }
        }
    }

    companion object {
        private val popupPlace = ActionPlaces.getPopupPlace("GitBranchesPopup.TopLevel.Branch.Actions")
        private val selectedRepo = DataKey.create<GitRepositoryModel>("Git.Widget.Selected.Repository")
        private val affected = DataKey.create<List<GitRepositoryModel>>("Git.Frontend.Repositories")
        private val selectedTrees = DataKey.create<List<GitWorkingTree>>("SELECTED_GIT_WORKING_TREE_IN_WORKING_TREE_TAB")
    }
}
