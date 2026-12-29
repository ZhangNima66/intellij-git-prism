package io.github.zhangnima66.gitprism.branch

import com.intellij.dvcs.repo.VcsRepositoryManager
import com.intellij.dvcs.repo.VcsRepositoryMappingListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.project.Project
import git4idea.commands.GitCommand
import git4idea.repo.GitRepository
import git4idea.repo.GitRepositoryChangeListener
import git4idea.repo.GitRepositoryManager
import kotlinx.coroutines.*
import io.github.zhangnima66.gitprism.git.hintQuery
import io.github.zhangnima66.gitprism.ui.GitHintsSettings
import java.util.WeakHashMap
import javax.swing.JTree
import javax.swing.SwingUtilities

@Service(Service.Level.PROJECT)
internal class MergedBranchService(private val project: Project, private val scope: CoroutineScope) : Disposable {
    // EDT only. Closed popups and log tabs must not be retained by the project.
    private val trees = WeakHashMap<JTree, List<String>>()
    private var target: MergeTarget? = null
    private var refresh: Job? = null
    private var byRoot = emptyMap<String, MergedBranches>()

    fun start() {
        val connection = project.messageBus.connect(this)
        connection.subscribe(GitRepository.GIT_REPO_CHANGE, GitRepositoryChangeListener { schedule() })
        connection.subscribe(VcsRepositoryManager.VCS_REPOSITORY_MAPPING_UPDATED, VcsRepositoryMappingListener { schedule() })
        configure()
    }

    fun configure() {
        val next = GitHintsSettings.read(project).activeBase
        if (target == next) return
        target = next
        refresh?.cancel()
        // Discard markers for the old base before starting the new query.
        byRoot = emptyMap()
        updateTrees()
        if (next != null) schedule(immediate = true)
    }

    private fun schedule(immediate: Boolean = false) {
        scope.launch(Dispatchers.EDT) {
            val selected = target ?: return@launch
            refresh?.cancel()
            refresh = scope.launch(Dispatchers.EDT) {
                if (!immediate) delay(500)
                val dirs = GitRepositoryManager.getInstance(project).repositories
                    .filter { !it.isDisposed && it.root.isValid }
                    .associateWith { it.repositoryFiles.commonGitDir.toNioPath() }
                val groups = withContext(Dispatchers.IO) { groupWorktreesByCommonDir(dirs) }
                val next = mutableMapOf<String, MergedBranches>()
                for (group in groups) {
                    val repos = group.filterNot { it.isDisposed }
                    val repo = repos.firstOrNull() ?: continue
                    val base = selected.resolve(
                        hasRemote = { name -> repos.any { repo -> repo.branches.remoteBranches.any { it.name == name } } },
                        hasLocal = { name -> repos.any { repo -> repo.branches.localBranches.any { it.name == name } } },
                    ) ?: continue
                    val rows = project.hintQuery(repo.root, GitCommand.FOR_EACH_REF, mergedArguments(base)) ?: continue
                    val label = base.removePrefix("refs/remotes/").removePrefix("refs/heads/")
                    val result = MergedBranches(label, mergedLocalNames(rows, selected.branch))
                    for (worktree in repos) next[worktree.root.path] = result
                }
                ensureActive()
                if (byRoot != next) {
                    byRoot = next
                    updateTrees()
                }
            }
        }
    }

    fun attach(tree: JTree, roots: List<String> = emptyList()) {
        if (trees.put(tree, roots) == roots && tree.cellRenderer is MergeRenderer) return
        update(tree, roots)
    }

    private fun updateTrees() {
        for ((tree, roots) in trees.toMap()) update(tree, roots)
    }

    private fun update(tree: JTree, roots: List<String>) {
        val old = tree.cellRenderer ?: return
        val delegate = if (old is MergeRenderer) old.detach() else old
        tree.cellRenderer = if (target != null) MergeRenderer(delegate, roots, byRoot) else delegate
    }

    override fun dispose() {
        refresh?.cancel()
        fun remove() {
            for (tree in trees.keys.toList()) {
                val renderer = tree.cellRenderer as? MergeRenderer ?: continue
                tree.cellRenderer = renderer.detach()
            }
            trees.clear()
        }
        if (SwingUtilities.isEventDispatchThread()) remove() else SwingUtilities.invokeLater { remove() }
    }
}
