package io.github.zhangnima66.gitprism.log

import com.intellij.dvcs.repo.Repository
import com.intellij.dvcs.ui.RepositoryChangesBrowserNode
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.FilePath
import com.intellij.openapi.vcs.ProjectLevelVcsManager
import com.intellij.openapi.vcs.changes.ChangeListManager
import com.intellij.openapi.vcs.changes.ChangesViewManager
import com.intellij.openapi.vcs.changes.ChangesViewModifier
import com.intellij.openapi.vcs.changes.ChangesViewWorkflowManager
import com.intellij.openapi.vcs.changes.ui.ChangesBrowserNode
import com.intellij.openapi.vcs.changes.ui.ChangesBrowserNodeRenderer
import com.intellij.openapi.vcs.changes.ui.ChangesBrowserUnversionedFilesNode
import com.intellij.openapi.vcs.changes.ui.ChangesViewModelBuilder
import com.intellij.openapi.vcs.changes.ui.TreeModelBuilder
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.ColorUtil
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.SimpleTextAttributes
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.tree.TreeModelAdapter
import com.intellij.vcs.log.ui.VcsLogColorManager
import com.intellij.vcsUtil.VcsUtil
import io.github.zhangnima66.gitprism.commit.CommitGeneration
import java.awt.Color
import javax.swing.event.TreeModelEvent
import javax.swing.tree.DefaultTreeModel

internal val changesView = UiFeature("worktree changes tree")
private val branchLabelStyle = UiFeature("Changes branch label")

internal class WorktreeChangesView(val project: Project) : ChangesViewModifier {
    @Volatile var filter = ChangesWorktreeFilter()
        private set(value) {
            // 切换范围不改变 IDEA 的勾选集合，所以不会触发 AI Commit 的 inclusionChanged。
            if (field.selected != value.selected) project.getServiceIfCreated(CommitGeneration::class.java)?.cancel()
            if (value.selected == null) largeUnversioned = emptyList()
            field = value
        }

    @Volatile private var largeUnversioned: List<FilePath> = emptyList()

    fun update(next: Map<VirtualFile, WorktreeStyle>) {
        val paths = if (next.isEmpty()) emptyList() else {
            ProjectLevelVcsManager.getInstance(project).getAllVcsRoots().map { it.path.path }
        }
        val refreshed = filter.refresh(next, paths)
        if (filter == refreshed) return
        filter = refreshed
        project.messageBus.syncPublisher(ChangesViewModifier.TOPIC).updated()
    }

    fun select(next: ChangesWorktreeFilter) {
        if (project.isDisposed || filter == next) return
        if (ChangesViewWorkflowManager.getInstance(project).commitWorkflowHandler?.workflow?.isExecuting == true) return
        // 原生刷新有延时。切换时立即撤下旧模型，避免旧勾选在新筛选条件下被提交。
        val view = ChangesViewManager.getInstanceEx(project).getOrCreateCommitChangesView()
        filter = next
        view.resetViewImmediatelyAndRefreshLater()
    }

    override fun modifyTreeModelBuilder(builder: ChangesViewModelBuilder) {
        changesView.attempt {
            if (builder !is TreeModelBuilder) return@attempt
            val snapshot = filter
            snapshot.filterTree(builder.myRoot)
            if (snapshot.selected != null) filterLargeGroup(builder, snapshot)
            styleChangesWhenBuilt(builder.myModel, snapshot.styles)
        }
    }

    // 超过 IDEA 的树内展示上限时，原生汇总行没有文件子节点。按筛选后的数量重新交给构建器。
    private fun filterLargeGroup(builder: TreeModelBuilder, snapshot: ChangesWorktreeFilter) {
        val summary = builder.myRoot.iterateNodeChildren().filterIsInstance<ChangesBrowserUnversionedFilesNode>()
            .firstOrNull { it.isManyFiles }
        if (summary == null) {
            largeUnversioned = emptyList()
            return
        }
        builder.myRoot.remove(summary)
        builder.setUnversioned(largeUnversioned.filter(snapshot::matches))
        ApplicationManager.getApplication().invokeLater {
            if (project.isDisposed || filter !== snapshot) return@invokeLater
            val paths = ChangeListManager.getInstance(project).unversionedFilesPaths
            if (paths == largeUnversioned) return@invokeLater
            largeUnversioned = paths
            project.messageBus.syncPublisher(ChangesViewModifier.TOPIC).updated()
        }
    }
}

internal fun styleChangesWhenBuilt(model: DefaultTreeModel, styles: Map<VirtualFile, WorktreeStyle>) {
    if (styles.isEmpty()) return
    val root = model.root as? ChangesBrowserNode<*> ?: return
    // IDEA 263 在 modifier 返回后才按名称排序，build() 最后会发送根节点结构事件。
    model.addTreeModelListener(object : TreeModelAdapter() {
        override fun treeStructureChanged(event: TreeModelEvent) {
            if (event.treePath.lastPathComponent !== root) return
            model.removeTreeModelListener(this)
            changesView.attempt {
                // Resolve all platform nodes and children before detaching a single native row.
                val groups = root.traverse().filterIsInstance<RepositoryChangesBrowserNode>()
                    .filter { it.javaClass == RepositoryChangesBrowserNode::class.java && it.userObject.root in styles }
                    .groupBy { it.parent }
                val edits = groups.values.flatMap { rows ->
                    val ordered = rows.toMutableList()
                    orderWorktrees(ordered, styles) { it.userObject.root }
                    rows.zip(ordered) { target, source ->
                        RowReplacement(target, source, styles.getValue(source.userObject.root).slot)
                    }
                }
                val started = mutableListOf<RowReplacement>()
                withRollback({ started.asReversed().forEach { it.restore() } }) {
                    for (edit in edits) {
                        started.add(edit)
                        edit.apply()
                    }
                }
            }
        }
    })
}

private class RowReplacement(
    private val target: RepositoryChangesBrowserNode,
    private val source: RepositoryChangesBrowserNode,
    slot: Int,
) {
    private val parent = target.parent
    private val index = parent.getIndex(target)
    private val children = source.iterateNodeChildren().toList()
    private val replacement = WorktreeChangesNode(source.userObject, slot).apply {
        if (!source.isMeaningfulNode) markAsHelperNode()
    }

    fun apply() {
        source.removeAllChildren()
        children.forEach(replacement::add)
        parent.remove(index)
        parent.insert(replacement, index)
    }

    fun restore() {
        if (replacement.parent === parent) parent.remove(replacement)
        if (target.parent == null) parent.insert(target, index)
        children.forEach(source::add)
    }
}

private class WorktreeChangesNode(repo: Repository, slot: Int) :
    RepositoryChangesBrowserNode(repo, RowColor(repo.root, slot)) {
    override fun render(renderer: ChangesBrowserNodeRenderer, selected: Boolean, expanded: Boolean, hasFocus: Boolean) {
        super.render(renderer, selected, expanded, hasFocus)
        branchLabelStyle.attempt {
            if (renderer.isShowingLocalChanges) {
                styleBranchLabel(renderer, renderer.foreground, renderer.background ?: UIUtil.getTreeBackground())
            }
        }
    }
}

internal fun styleBranchLabel(row: SimpleColoredComponent, foreground: Color, background: Color) {
    // IDEA 263 将分支作为最后一段带底色的文字。没有分支时保留原生文件计数。
    if (row.fragmentCount == 0) return
    val label = row.iterator(row.fragmentCount - 1)
    if (label.next().isBlank() || label.tag != null) return
    if (!label.textAttributes.isOpaque || label.textAttributes.bgColor == null) return

    // 复用原生圆角绘制，不附加点击动作，保留分支原文和提示。
    val rounded = SimpleTextAttributes.STYLE_CLICKABLE or SimpleTextAttributes.STYLE_HOVERED
    // 深色主题选中行的蓝底对比度较低，少混入一些背景色。
    val fade = if (ColorUtil.isDark(background)) 0.22 else 0.38
    label.textAttributes = SimpleTextAttributes(rounded, ColorUtil.mix(foreground, background, fade))
}

private class RowColor(private val root: VirtualFile, private val slot: Int) : VcsLogColorManager {
    override fun getPaths() = listOf(VcsUtil.getFilePath(root))
    override fun getPathColor(path: FilePath, colorSpace: String) = WorktreePalette.color(slot)
}
