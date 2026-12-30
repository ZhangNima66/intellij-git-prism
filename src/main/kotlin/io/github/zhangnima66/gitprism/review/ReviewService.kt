package io.github.zhangnima66.gitprism.review

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogBuilder
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.ide.progress.withBackgroundProgress
import com.intellij.ui.dsl.builder.panel
import com.intellij.vcs.log.impl.HashImpl
import git4idea.commands.Git
import git4idea.commands.GitLineHandler
import git4idea.log.GitLogDiffHandler
import git4idea.repo.GitRepository
import io.github.zhangnima66.gitprism.branch.groupWorktreesByCommonDir
import kotlinx.coroutines.*

internal const val reviewTitle = "Show Diff from Merge Base"

@Service(Service.Level.PROJECT)
internal class ReviewService(private val project: Project, private val scope: CoroutineScope) {
    fun show(review: Review, base: List<GitRepository>, target: List<GitRepository>) {
        scope.launch(Dispatchers.EDT) {
            try {
                val repo = selectRepository(base, target) ?: return@launch
                val root = repo.root
                val range = withBackgroundProgress(project, reviewTitle) {
                    compare(review, root)
                } ?: return@launch
                if (project.isDisposed || repo.isDisposed || !root.isValid) return@launch
                // Null paths means the entire root, independent of the current Log filters.
                GitLogDiffHandler(project).showDiffForPaths(root, null, HashImpl.build(range.first), HashImpl.build(range.second))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                if (e !is ReviewFailure) Logger.getInstance(javaClass).warn(reviewTitle, e)
                report(e.message ?: "无法比较分支，请检查 Git 仓库。", NotificationType.WARNING)
            }
        }
    }

    private suspend fun selectRepository(base: List<GitRepository>, target: List<GitRepository>): GitRepository? {
        val dirs = (target + base).filter { !it.isDisposed && it.root.isValid }
            .associateWith { it.repositoryFiles.commonGitDir.toNioPath() }
        val groups = withContext(Dispatchers.IO) { groupWorktreesByCommonDir(dirs) }
        val roots = reviewRoots(groups, base, target)
        if (roots.isEmpty()) throw ReviewFailure("所选分支没有可共同使用的 Git 仓库，请检查仓库和分支。")
        val repo = choose(roots, "两个分支同时存在于多个仓库，请选择要审查的仓库。") { it.root.path } ?: return null
        if (repo.isDisposed || !repo.root.isValid) throw ReviewFailure("所选仓库已不可用。")
        return repo
    }

    private suspend fun compare(review: Review, root: VirtualFile): Pair<String, String>? = withContext(Dispatchers.IO) {
        val git = MergeBase { command, args ->
            ensureActive()
            val handler = GitLineHandler(project, root, command)
            handler.setSilent(true)
            handler.setEnableInteractiveCallbacks(false)
            handler.addCustomEnvironmentVariable("GIT_NO_LAZY_FETCH", "1")
            handler.addParameters(args)
            Git.getInstance().runCommand(handler)
        }
        val snapshot = git.resolve(review)
        val start = withContext(Dispatchers.EDT) {
            choose(snapshot.starts, "存在多个最佳共同祖先，请选择比较起点。") { it }
        } ?: return@withContext null
        val message = when {
            snapshot.base == snapshot.target -> "两个分支均指向 ${start.take(10)}，没有文件差异。"
            start == snapshot.target -> "${review.baseLabel} 已包含 ${review.targetLabel} 的全部提交，没有新增变化。"
            !git.hasChanges(start, snapshot.target) -> "${review.targetLabel} 与共同祖先 ${start.take(10)} 的文件树相同，没有文件差异。"
            else -> return@withContext start to snapshot.target
        }
        withContext(Dispatchers.EDT) { report(message) }
        null
    }

    private fun <T> choose(options: List<T>, prompt: String, label: (T) -> String): T? {
        if (project.isDisposed) return null
        if (options.size == 1) return options.single()
        val choices = ComboBox(options.map(label).toTypedArray())
        val dialog = DialogBuilder(project).apply {
            setTitle(reviewTitle)
            setCenterPanel(panel {
                row { label(prompt) }
                row { cell(choices) }
            })
            setPreferredFocusComponent(choices)
        }
        return if (dialog.showAndGet()) options.getOrNull(choices.selectedIndex) else null
    }

    private fun report(text: String, type: NotificationType = NotificationType.INFORMATION) {
        if (project.isDisposed) return
        NotificationGroupManager.getInstance().getNotificationGroup("Git Prism")
            .createNotification(reviewTitle, StringUtil.escapeXmlEntities(text), type).notify(project)
    }
}
