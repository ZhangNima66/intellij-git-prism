package io.github.zhangnima66.gitprism.deleted

import com.intellij.codeInsight.hint.HintManager
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.colors.EditorColors
import com.intellij.openapi.editor.colors.EditorFontType
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.editor.event.EditorFactoryEvent
import com.intellij.openapi.editor.event.EditorFactoryListener
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.editor.highlighter.EditorHighlighterFactory
import com.intellij.openapi.application.EDT
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vcs.VcsException
import com.intellij.openapi.vcs.actions.ActiveAnnotationGutter
import com.intellij.openapi.vcs.changes.actions.diff.ShowDiffAction
import com.intellij.openapi.vcs.annotate.FileAnnotation
import com.intellij.vcsUtil.VcsUtil
import com.intellij.vcs.log.impl.HashImpl
import com.intellij.vcs.log.impl.VcsLogNavigationUtil
import git4idea.GitRevisionNumber
import git4idea.GitVcs
import git4idea.commands.GitCommand
import git4idea.repo.GitRepository
import git4idea.repo.GitRepositoryChangeListener
import kotlinx.coroutines.*
import io.github.zhangnima66.gitprism.git.hintQuery
import java.awt.Cursor
import javax.swing.SwingUtilities

// ActiveAnnotationGutter makes the native Close Annotations command remove this column too.
internal class DeletedLinesGutter(
    private val editor: EditorEx,
    private val repo: GitRepository,
    private val head: String,
    private val path: String,
    parent: CoroutineScope,
    private var annotation: FileAnnotation,
) : ActiveAnnotationGutter, Disposable {
    private val project = checkNotNull(editor.project)
    private val file = checkNotNull(editor.virtualFile)
    private lateinit var padding: AnnotationPadding
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext.job) + Dispatchers.EDT)
    private val records = mutableListOf<Deletion>()
    private var located = emptyList<LocatedDeletion>()
    private var markers = emptyMap<Int, List<LocatedDeletion>>()
    private var consumed = 0
    private var more = true
    private var remap: Job? = null
    private var expansion: Job? = null
    private var expanded: LocatedDeletion? = null
    private var view: DeletionView? = null
    private lateinit var scale: Lazy<AnnotationScale>
    private var popup: JBPopup? = null
    private var detached = true
    var loading = false
        private set

    private fun attachColumns() {
        val columns = editor.gutter.textAnnotations.filterIsInstance<ActiveAnnotationGutter>()
        val native = columns.firstOrNull { editor.gutterComponentEx.getAction(it) != null } ?: columns.first()
        padding = AnnotationPadding(native, editor.gutterComponentEx.annotationsAreaWidth)
        scale = lazy { AnnotationScale(annotation, records) }
        detached = false
        editor.gutter.registerTextAnnotation(padding, padding)
        editor.gutter.registerTextAnnotation(this, this)
        view?.updatePadding(padding)
    }

    fun start() {
        attachColumns()
        EditorFactory.getInstance().addEditorFactoryListener(object : EditorFactoryListener {
            override fun editorReleased(event: EditorFactoryEvent) {
                if (event.editor === editor) close()
            }
        }, this)
        project.messageBus.connect(this).subscribe(GitRepository.GIT_REPO_CHANGE, GitRepositoryChangeListener {
            if (it == repo) scope.launch { if (!valid()) close() }
        })
        editor.document.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                markers = emptyMap()
                located = emptyList()
                collapse()
                popup?.cancel()
                if (!loading) mapToDocument(afterEdit = true)
            }
        }, this)
        load()
    }

    private fun valid() = scope.isActive && !editor.isDisposed && !project.isDisposed && !repo.isDisposed &&
        file.isValid && repo.currentRevision == head && file.path == repo.root.path.trimEnd('/') + "/" + path

    private fun load() {
        if (!more || loading || !valid()) return
        loading = true
        remap?.cancel()
        scope.launch {
            val rows = project.hintQuery(repo.root, GitCommand.LOG, historyArguments(head, path, consumed))
            val page = rows?.let {
                withContext(Dispatchers.Default) {
                    try { parsePage(it) } catch (_: IllegalArgumentException) { null }
                }
            }
            if (!valid()) return@launch close()
            loading = false
            if (page == null) {
                message("读取删除历史失败，请重试")
                if (consumed == 0) close()
                return@launch
            }
            val additional = consumed > 0
            records.addAll(page.deletions)
            consumed += page.count
            more = page.more
            mapToDocument(openList = additional, firstLoad = !additional)
        }
    }

    private fun mapToDocument(afterEdit: Boolean = false, openList: Boolean = false, firstLoad: Boolean = false) {
        remap?.cancel()
        remap = scope.launch {
            if (afterEdit) delay(300)
            if (!valid()) return@launch close()
            val doc = editor.document
            val stamp = doc.modificationStamp
            val snapshot = doc.immutableCharSequence
            val changes = records.toList()
            val locations = withContext(Dispatchers.Default) { locate(changes, snapshot.toString()) }
            if (!valid()) return@launch close()
            if (stamp != doc.modificationStamp) return@launch
            located = locations
            val previousMarkers = markers
            markers = located.filter { it.gap != null }.groupBy { it.gap!!.coerceAtMost(doc.lineCount - 1) }
            // A newly loaded page can add older records to the currently expanded group.
            expanded?.takeIf { it.gap != null }?.let { item ->
                val row = item.gap!!.coerceAtMost(doc.lineCount - 1)
                val group = markers[row]
                if (group != null && group.size != previousMarkers[row]?.size) expand(item, group)
            }
            editor.gutterComponentEx.revalidateMarkup()
            editor.gutterComponentEx.repaint()
            if (openList || firstLoad && markers.isEmpty()) showHistory()
            else if (firstLoad && located.any { it.gap == null })
                message("另有 ${located.count { it.gap == null }} 处位置不确定，可在 Deleted Lines History 中查看")
        }
    }

    override fun getLineText(line: Int, editor: Editor): String? {
        val group = markers[line] ?: return if (line == 0 && markers.isEmpty()) "…" else null
        return "−${group.sumOf { it.deletion.lines.size }}"
    }

    override fun getToolTip(line: Int, editor: Editor): String? {
        val items = markers[line] ?: return if (line == 0 && markers.isEmpty()) "Deleted Lines History" else null
        return "此处曾删除 ${items.sumOf { it.deletion.lines.size }} 行，${items.size} 条记录。点击展开或收起"
    }

    override fun getStyle(line: Int, editor: Editor) = EditorFontType.PLAIN
    override fun getColor(line: Int, editor: Editor) = EditorColors.ANNOTATIONS_COLOR
    override fun getBgColor(line: Int, editor: Editor) = null
    override fun getPopupActions(line: Int, editor: Editor) = emptyList<AnAction>()
    override fun getCursor(line: Int): Cursor =
        if (getLineText(line, editor) == null) Cursor.getDefaultCursor() else Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)

    override fun doAction(line: Int) {
        val group = markers[line]
        if (group == null) {
            if (line == 0 && markers.isEmpty()) showHistory()
            return
        }
        if (expanded in group) collapse() else expand(group.first(), group)
    }

    private fun expand(item: LocatedDeletion, group: List<LocatedDeletion>) {
        collapse()
        expanded = item
        expansion = scope.launch {
            if (!valid()) return@launch close()
            val deletion = item.deletion
            val authors = async { previous(deletion) }
            val highlighter = EditorHighlighterFactory.getInstance()
                .createEditorHighlighter(file.fileType, editor.colorsScheme, project)
            // Tokenize the immutable snapshot before attaching the highlighter to any Swing component.
            val text = withContext(Dispatchers.Default) {
                deletion.lines.joinToString("\n").also { highlighter.setText(it) }
            }
            if (!valid() || expanded !== item) return@launch
            val annotations = DeletionAnnotations(editor, deletion, scale.value, scope, repo.root, ::jump, ::diff, ::showHistory)
            val preview = DeletionView(editor, deletion, text, highlighter, annotations, ::collapse, ::showHistory)
            view = preview
            showPreview(preview, item, group)
            val lines = authors.await()
            if (!valid() || view !== preview) return@launch
            if (lines == null) return@launch message("无法读取删除前的 Blame")
            preview.setAuthors(lines)
        }
    }

    private fun showPreview(preview: DeletionView, item: LocatedDeletion, group: List<LocatedDeletion>) {
        if (group.size > 1) {
            val index = group.indexOf(item)
            preview.button("${index + 1}/${group.size}  ›") { expand(group[(index + 1) % group.size], group) }
        }
        if (item.gap == null || !preview.embed(item.gap, padding)) {
            val details = preview.detached(item.gap)
            Disposer.register(details) { if (view === preview) collapse() }
            showPopup(details)
        } else {
            preview.reveal()
        }
    }

    private fun collapse() {
        expansion?.cancel()
        expansion = null
        expanded = null
        val old = view ?: return
        view = null
        if (popup?.isVisible == true) popup?.cancel()
        Disposer.dispose(old)
    }

    fun showHistory() {
        if (!valid() || loading) return
        val choices = located.map { item ->
            val line = item.gap?.let { "L${(it + 1).coerceAtMost(editor.document.lineCount)}" } ?: "位置不确定"
            val d = item.deletion
            Choice("$line   −${d.lines.size}    ${d.commit.title}    ${d.lines.firstOrNull { it.isNotBlank() }?.trim().orEmpty().take(64)}") {
                val gap = item.gap
                if (gap == null) expand(item, listOf(item))
                else {
                    val row = gap.coerceAtMost(editor.document.lineCount - 1)
                    val group = markers[row] ?: return@Choice
                    expand(item, group)
                }
            }
        }.toMutableList()
        if (more) choices.add(Choice("加载更早的 $PAGE_SIZE 次文件变更…", ::load))
        if (choices.isEmpty()) return message("已查看 $consumed 次文件变更，没有找到纯删除记录")
        showPopup(choicesPopup("删除历史 · 已查看 $consumed 次文件变更", choices))
    }

    private suspend fun previous(deletion: Deletion): List<LineCommit>? {
        val rows = project.hintQuery(repo.root, GitCommand.BLAME, previousArguments(deletion, path)) ?: return null
        return withContext(Dispatchers.Default) {
            try { parsePrevious(rows, deletion) } catch (_: IllegalArgumentException) { null }
        }
    }

    private fun diff(commit: LineCommit) {
        if (!valid()) return
        popup?.cancel()
        val provider = GitVcs.getInstance(project).committedChangesProvider ?: return
        scope.launch {
            val change = withContext(Dispatchers.IO) {
                try {
                    val entry = provider.getOneList(file, GitRevisionNumber(commit.hash)) ?: return@withContext null
                    val target = entry.second ?: VcsUtil.getFilePath(file)
                    entry.first.changes.firstOrNull { it.afterRevision?.file == target || it.beforeRevision?.file == target }
                } catch (_: VcsException) { null }
            }
            if (!valid()) return@launch
            if (change == null) return@launch message("未找到此提交中的文件变更")
            ShowDiffAction.showDiffForChange(project, listOf(change))
        }
    }

    private fun jump(commit: LineCommit) {
        if (!valid()) return
        popup?.cancel()
        VcsLogNavigationUtil.jumpToRevisionAsync(project, repo.root, HashImpl.build(commit.hash), VcsUtil.getFilePath(file))
            .whenComplete { found, _ -> if (found != true) scope.launch { message("Git Log 未找到 ${commit.hash.take(10)}") } }
    }

    private fun showPopup(next: JBPopup) {
        popup?.cancel()
        popup = next
        next.showInBestPositionFor(editor)
    }

    private fun message(text: String) {
        if (!editor.isDisposed) HintManager.getInstance().showInformationHint(editor, text)
    }

    fun close() {
        if (scope.isActive) Disposer.dispose(this)
    }

    override fun gutterClosed() {
        detached = true
        // Git4Idea replaces the native annotation in one EDT turn when file history arrives late.
        // Wait until the replacement columns are registered before distinguishing reload from close.
        scope.launch {
            yield()
            if (!valid()) return@launch close()
            val replacement = editor.nativeAnnotation()
            if (replacement == null || replacement.isClosed || replacement === annotation) return@launch close()
            annotation = replacement
            attachColumns()
        }
    }

    override fun dispose() {
        scope.cancel()
        fun clear() {
            popup?.cancel()
            collapse()
            if (!detached && !editor.isDisposed) editor.gutter.closeTextAnnotations(listOf(padding, this))
        }
        if (SwingUtilities.isEventDispatchThread()) clear() else SwingUtilities.invokeLater { clear() }
    }
}
