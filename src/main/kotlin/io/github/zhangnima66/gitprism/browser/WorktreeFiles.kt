package io.github.zhangnima66.gitprism.browser

import com.intellij.icons.AllIcons
import com.intellij.ide.dnd.aware.DnDAwareTree
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vcs.FileStatusListener
import com.intellij.openapi.vcs.FileStatusManager
import com.intellij.openapi.vcs.VcsDataKeys
import com.intellij.openapi.vcs.changes.ChangeListManager
import com.intellij.openapi.vfs.*
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.*
import com.intellij.ui.ColoredTreeCellRenderer
import com.intellij.ui.PopupHandler
import com.intellij.ui.TreeSpeedSearch
import kotlinx.coroutines.*
import java.awt.event.HierarchyEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.AbstractAction
import javax.swing.JTree
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.event.TreeExpansionEvent
import javax.swing.event.TreeExpansionListener
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel
import javax.swing.tree.TreePath
import javax.swing.tree.TreeSelectionModel

private class Item(val file: VirtualFile) : DefaultMutableTreeNode(
    file, file.isDirectory && !file.`is`(VFileProperty.SYMLINK),
) {
    var loading: Job? = null
    override fun toString() = file.name
}

/** Swing 模型只在 EDT 上修改。隐藏视图或切换工作树时丢弃整棵树和未完成的加载。 */
internal class WorktreeFiles(
    private val project: Project,
    private val state: BrowserState,
    private val onBranchChange: () -> Unit,
) : DnDAwareTree(DefaultTreeModel(null, true)), UiDataProvider {
    private val files get() = model as DefaultTreeModel
    private val status = FileStatusManager.getInstance(project)
    private val opened = mutableMapOf<VirtualFile, Item>()
    private var lifetime: Disposable? = null
    private var scope: CoroutineScope? = null
    private var colors: WorktreeFileColors? = null
    private var reveal: VirtualFile? = null
    private val selectedFile get() = (lastSelectedPathComponent as? Item)?.file?.takeIf { it.isValid }

    init {
        isRootVisible = false
        setShowsRootHandles(true)
        selectionModel.selectionMode = TreeSelectionModel.SINGLE_TREE_SELECTION
        setCellRenderer(object : ColoredTreeCellRenderer() {
            override fun customizeCellRenderer(
                tree: JTree, value: Any?, selected: Boolean, expanded: Boolean, leaf: Boolean, row: Int, hasFocus: Boolean,
            ) {
                val file = (value as? Item)?.file?.takeIf { it.isValid } ?: return
                icon = if (file.isDirectory) AllIcons.Nodes.Folder
                else FileTypeManager.getInstance().getFileTypeByFileName(file.name).icon ?: AllIcons.FileTypes.Any_type
                colors?.appendName(this, file) ?: append(file.name)
            }
        })
        TreeSpeedSearch.installOn(this, false) { it.lastPathComponent.toString() }
        addTreeExpansionListener(object : TreeExpansionListener {
            override fun treeExpanded(e: TreeExpansionEvent) {
                val item = e.path.lastPathComponent as? Item ?: return
                if (item.parent == null) return
                state.expanded.add(item.file)
                if (opened[item.file] !== item) load(item)
            }

            override fun treeCollapsed(e: TreeExpansionEvent) {
                val item = e.path.lastPathComponent as? Item ?: return
                if (item.parent == null) return
                state.expanded.remove(item.file)
                forget(item)
            }
        })
        addHierarchyListener {
            if (it.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) restart()
        }
        installFileActions()
    }

    fun restart() {
        stop()
        val root = state.selected?.takeIf { it.isValid && isShowing && !project.isDisposed } ?: return
        val visible = Disposer.newDisposable("Git Prism Worktrees")
        lifetime = visible
        val jobs = CoroutineScope(SupervisorJob() + Dispatchers.EDT)
        scope = jobs
        val visibleColors = WorktreeFileColors(jobs, { status.getStatus(it).color }) { repaint() }
        colors = visibleColors
        val connection = project.messageBus.connect(visible)
        status.addFileStatusListener(object : FileStatusListener {
            override fun fileStatusesChanged() {
                jobs.launch { visibleColors.invalidate() }
            }

            override fun fileStatusChanged(virtualFile: VirtualFile) {
                jobs.launch { visibleColors.invalidate(virtualFile) }
            }
        }, visible)
        connection.subscribe(git4idea.repo.GitRepository.GIT_REPO_CHANGE, git4idea.repo.GitRepositoryChangeListener {
            jobs.launch { onBranchChange() }
        })
        connection.subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
            override fun after(events: List<VFileEvent>) {
                val changed = changedParents(events, opened.keys)
                if (changed.isNotEmpty()) jobs.launch { changed.forEach { opened[it]?.let(::load) } }
            }
        })
        onBranchChange()
        state.expanded.removeIf { !it.isValid || !VfsUtilCore.isAncestor(root, it, true) }
        val top = Item(root)
        files.setRoot(top)
        load(top)
    }

    fun stop() {
        scope?.cancel()
        scope = null
        colors = null
        lifetime?.let(Disposer::dispose)
        lifetime = null
        reveal = null
        opened.clear()
        files.setRoot(null)
    }

    fun refresh() {
        val dirs = opened.keys.filter { it.isValid }
        if (dirs.isNotEmpty()) VfsUtil.markDirtyAndRefresh(true, false, false, *dirs.toTypedArray())
    }

    private fun forget(item: Item) {
        if (opened[item.file] !== item) return
        opened.values.removeIf {
            val remove = item.isNodeDescendant(it)
            if (remove) it.loading?.cancel()
            remove
        }
        item.removeAllChildren()
    }

    private fun load(item: Item) {
        val jobs = scope ?: return
        val dir = item.file
        if (!dir.isValid) return
        opened[dir] = item
        item.loading?.cancel()
        item.loading = jobs.launch {
            val children = readAction {
                if (!dir.isValid) emptyList() else browserFiles(dir.children.asList())
            }
            if (!dir.isValid || item.root !== files.root) return@launch
            item.loading = null
            val previous = lastSelectedPathComponent as? Item
            val nodes = item.children().asSequence().map { it as Item }.associateBy { it.file }
            for (old in nodes.values) if (!old.file.isValid || old.file.parent != dir) forget(old)
            item.removeAllChildren()
            for (file in children) {
                if (file.isValid && file.parent == dir) item.add(nodes[file] ?: Item(file))
            }
            files.nodeStructureChanged(item)
            // 结构变化后 Swing 会折叠后代。复用仍展开的节点，不重复读取子目录。
            for (node in item.preorderEnumeration().asSequence().filterIsInstance<Item>()) {
                if (node !== item && node.file in state.expanded) expandPath(TreePath(node.path))
            }
            if (previous != null && item.isNodeDescendant(previous)) selectionPath = TreePath(previous.path)
            if (item.parent == null) emptyText.text = "此工作树没有可显示的文件"
            reveal?.let(::selectFile)
        }
    }

    fun selectFile(target: VirtualFile) {
        var node = files.root as? Item ?: return
        if (!VfsUtilCore.isAncestor(node.file, target, true)) return
        reveal = null
        while (node.file != target) {
            if (node.loading?.isActive == true && node.childCount == 0) {
                reveal = target
                return
            }
            node = node.children().asSequence().filterIsInstance<Item>()
                .firstOrNull { VfsUtilCore.isAncestor(it.file, target, false) } ?: return
            if (node.file != target) expandPath(TreePath(node.path))
        }
        reveal = null
        selectionPath = TreePath(node.path)
        scrollPathToVisible(selectionPath)
    }

    override fun uiDataSnapshot(sink: DataSink) {
        sink[CommonDataKeys.PROJECT] = project
        val file = selectedFile ?: return
        sink[CommonDataKeys.VIRTUAL_FILE] = file
        sink[CommonDataKeys.VIRTUAL_FILE_ARRAY] = arrayOf(file)
        if (file.isDirectory) return
        sink[CommonDataKeys.NAVIGATABLE] = OpenFileDescriptor(project, file)
        val change = ChangeListManager.getInstance(project).getChange(file) ?: return
        sink[VcsDataKeys.CHANGES] = arrayOf(change)
        sink[VcsDataKeys.SELECTED_CHANGES] = arrayOf(change)
        sink[VcsDataKeys.CHANGES_SELECTION] = com.intellij.openapi.ListSelection.createSingleton(change)
    }

    private fun installFileActions() {
        val manager = ActionManager.getInstance()
        val menu = DefaultActionGroup().apply {
            manager.getAction("Diff.ShowDiff")?.let { add(it) }
            addSeparator()
            add(manager.getAction("ProjectViewPopupMenu"))
        }
        PopupHandler.installPopupMenu(this, menu, ActionPlaces.PROJECT_VIEW_POPUP)
        addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2 && SwingUtilities.isLeftMouseButton(e) && getPathForLocation(e.x, e.y) != null) {
                    openFile()
                }
            }
        })
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "open")
        actionMap.put("open", object : AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent) {
                val path = selectionPath ?: return
                if (selectedFile?.isDirectory == true) {
                    if (isExpanded(path)) collapsePath(path) else expandPath(path)
                } else openFile()
            }
        })
    }

    private fun openFile() {
        val file = selectedFile ?: return
        if (!file.isDirectory) OpenFileDescriptor(project, file).navigate(true)
    }
}

/** 文件内容变化由编辑器和 Git 状态监听处理。只重读展开且直接增删、改名的目录。 */
internal fun changedParents(events: List<VFileEvent>, opened: Set<VirtualFile>): Set<VirtualFile> {
    val result = mutableSetOf<VirtualFile>()
    fun mark(dir: VirtualFile?) {
        if (dir != null && dir in opened) result.add(dir)
    }
    for (event in events) {
        when (event) {
            is VFileMoveEvent -> {
                mark(event.oldParent)
                mark(event.newParent)
            }
            is VFileCreateEvent -> mark(event.parent)
            is VFileCopyEvent -> mark(event.newParent)
            is VFileDeleteEvent -> mark(event.file.parent)
            is VFilePropertyChangeEvent -> if (event.isRename) mark(event.file.parent)
        }
    }
    return result
}
