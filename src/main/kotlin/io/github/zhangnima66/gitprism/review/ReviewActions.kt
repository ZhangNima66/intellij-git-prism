@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package io.github.zhangnima66.gitprism.review

import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.vcs.git.actions.branch.GitBranchActionToBeWrapped
import git4idea.GitBranch
import git4idea.GitReference
import git4idea.repo.GitRepository
import git4idea.ui.branch.dashboard.BranchInfo
import git4idea.ui.branch.dashboard.GIT_BRANCHES_TREE_SELECTION
import io.github.zhangnima66.gitprism.log.UiFeature

private val logMenu = UiFeature("Log merge base actions")
private val branchPopupPlaces = setOf(
    ActionPlaces.getPopupPlace("GitBranchesPopup.TopLevel.Branch.Actions"),
    ActionPlaces.getPopupPlace("GitBranchesPopup.SingleRepo.Branch.Actions"),
)
private val popup = UiFeature("branch popup merge base action")
private val Review.description get() = "审查 $targetLabel 自与 $baseLabel 的共同祖先以来的已提交文件变化"

internal class ReviewGroup(native: ActionGroup) : ActionGroupWrapper(native) {
    override fun getChildren(e: AnActionEvent?): Array<out AnAction> {
        val native = super.getChildren(e)
        if (e == null) return native
        return logMenu.attempt {
            val index = native.indexOfFirst { it.javaClass.simpleName == "ShowArbitraryBranchesFileDiffAction" }
            if (index < 0) return native
            val selection = e.getData(GIT_BRANCHES_TREE_SELECTION) ?: return native
            if (selection.selectedNodes.size != 2) return native
            val rows = selection.selectedRefsToRepositories
            if (rows.size != 2) return native
            val branches = rows.associate { (info, repos) ->
                val ref = (info as? BranchInfo)?.branch?.fullName ?: return native
                ref to repos
            }
            if (branches.size != 2) return native
            val (a, b) = branches.keys.toList()
            val actions = reviewDirections(a, b).map { review ->
                ReviewBranchAction(review, branches.getValue(review.base), branches.getValue(review.target))
            }
            if (actions.isEmpty()) return native
            val menu = DefaultActionGroup(reviewTitle, true).apply { addAll(actions) }
            native.toMutableList().apply { add(index + 1, menu) }.toTypedArray()
        } ?: native
    }
}

private class ReviewBranchAction(
    private val review: Review,
    private val base: List<GitRepository>,
    private val target: List<GitRepository>,
) : DumbAwareAction() {
    init {
        templatePresentation.setText("Review ${review.targetLabel}", false)
        templatePresentation.description = review.description
    }
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun actionPerformed(e: AnActionEvent) {
        e.project?.service<ReviewService>()?.show(review, base, target)
    }
}

// Use only the explicit backend context supplied by the branch popup. Git4Idea's
// general repository resolver can guess a root when the popup provides none.
internal val selectedRef = DataKey.create<GitReference>("Git.Selected.Ref")
internal val affectedRepositories = DataKey.create<List<GitRepository>>("Git.Repositories")

class ReviewCurrentBranchAction : DumbAwareAction(), GitBranchActionToBeWrapped {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    private fun selection(e: AnActionEvent): Pair<Review, List<GitRepository>>? {
        if (e.project == null || e.place !in branchPopupPlaces) return null
        val branch = e.getData(selectedRef) as? GitBranch ?: return null
        val repos = e.getData(affectedRepositories) ?: return null
        if (repos.any { it.isDisposed || it.isFresh }) return null
        val review = currentReview(branch.fullName, repos.map { it.currentBranch?.fullName }) ?: return null
        return review to repos
    }

    override fun update(e: AnActionEvent) {
        val review = popup.attempt { selection(e)?.first }
        e.presentation.isEnabledAndVisible = review != null
        e.presentation.description = review?.description
    }

    override fun actionPerformed(e: AnActionEvent) {
        val (review, repos) = popup.attempt { selection(e) } ?: return
        e.project?.service<ReviewService>()?.show(review, repos, repos)
    }
}
