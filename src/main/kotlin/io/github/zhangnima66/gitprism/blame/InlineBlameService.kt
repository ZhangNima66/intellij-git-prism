package io.github.zhangnima66.gitprism.blame

import com.intellij.dvcs.repo.VcsRepositoryManager
import com.intellij.dvcs.repo.VcsRepositoryMappingListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.EditorKind
import com.intellij.openapi.editor.Inlay
import com.intellij.openapi.editor.event.*
import com.intellij.openapi.editor.ex.DocumentEx
import com.intellij.openapi.editor.ex.EditorEventMulticasterEx
import com.intellij.openapi.editor.ex.FocusChangeListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.changes.ChangeListManager
import com.intellij.openapi.vfs.VfsUtilCore
import git4idea.commands.GitCommand
import git4idea.repo.GitRepository
import git4idea.repo.GitRepositoryChangeListener
import git4idea.repo.GitRepositoryManager
import kotlinx.coroutines.*
import io.github.zhangnima66.gitprism.git.hintQuery
import io.github.zhangnima66.gitprism.ui.GitHintsSettings

private const val CARET_DELAY_MS = 60L
private const val EDIT_DELAY_MS = 300L

@Service(Service.Level.PROJECT)
internal class InlineBlameService(private val project: Project, private val scope: CoroutineScope) : Disposable {
    private var editor: Editor? = null
    private var job: Job? = null
    private var inlay: Inlay<*>? = null
    private var cache: BlameCache? = null
    private var renderedHead: String? = null
    private var enabled = false

    fun start() {
        val factory = EditorFactory.getInstance()
        val events = factory.eventMulticaster
        events.addCaretListener(object : CaretListener {
            override fun caretPositionChanged(event: CaretEvent) {
                if (event.editor === editor && event.oldPosition.line != event.newPosition.line) {
                    schedule(editing = (event.editor.document as? DocumentEx)?.isInEventsHandling == true)
                }
            }
        }, this)
        events.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                if (event.document === editor?.document) schedule(editing = true)
            }
        }, this)
        (events as? EditorEventMulticasterEx)?.addFocusChangeListener(object : FocusChangeListener {
            override fun focusGained(editor: Editor) {
                if (enabled && editor.project === project) select(editor)
            }
        }, this)
        factory.addEditorFactoryListener(object : EditorFactoryListener {
            override fun editorReleased(event: EditorFactoryEvent) {
                if (event.editor === editor) select(null)
            }
        }, this)
        val connection = project.messageBus.connect(this)
        connection.subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER, object : FileEditorManagerListener {
            override fun selectionChanged(event: FileEditorManagerEvent) {
                if (enabled) select(event.manager.selectedTextEditor)
            }
        })
        connection.subscribe(GitRepository.GIT_REPO_CHANGE, GitRepositoryChangeListener { repo ->
            scope.launch(Dispatchers.EDT) {
                val file = editor?.virtualFile ?: return@launch
                // A fetch often changes only remote refs. Keep the current hint in that case.
                if (inlay?.isValid == true && repo.currentRevision == renderedHead) return@launch
                if (VfsUtilCore.isAncestor(repo.root, file, false)) schedule()
            }
        })
        connection.subscribe(VcsRepositoryManager.VCS_REPOSITORY_MAPPING_UPDATED, VcsRepositoryMappingListener {
            scope.launch(Dispatchers.EDT) {
                cache = null
                schedule()
            }
        })
        configure()
    }

    fun configure() {
        if (enabled == GitHintsSettings.blame) return
        enabled = GitHintsSettings.blame
        select(if (enabled) FileEditorManager.getInstance(project).selectedTextEditor else null)
    }

    private fun select(candidate: Editor?) {
        val next = candidate?.takeIf { !it.isDisposed && it.editorKind == EditorKind.MAIN_EDITOR &&
            !it.isOneLineMode && it.project === project && it.virtualFile?.isInLocalFileSystem == true }
        if (next === editor && (next == null || job?.isActive == true || inlay?.isValid == true)) return
        cache = null
        editor = next
        schedule()
    }

    private fun schedule(editing: Boolean = false) {
        job?.cancel()
        inlay?.dispose()
        inlay = null
        renderedHead = null
        if (editing) cache = null
        val active = editor ?: return
        job = scope.launch(Dispatchers.EDT) {
            // Avoid editor and VCS lookups during a burst of edits or an editor switch.
            val canReuse = cache != null
            if (!canReuse) delay(if (editing) EDIT_DELAY_MS else CARET_DELAY_MS)
            if (active.isDisposed || !active.contentComponent.isShowing) return@launch
            val file = FileDocumentManager.getInstance().getFile(active.document) ?: return@launch
            val repo = GitRepositoryManager.getInstance(project).getRepositoryForFileQuick(file) ?: return@launch
            val head = repo.currentRevision ?: return@launch
            val doc = active.document
            val line = active.caretModel.logicalPosition.line
            if (line !in 0 until doc.lineCount || doc.textLength == 0) return@launch
            val stamp = doc.modificationStamp
            val path = file.path
            val lines = cache?.takeIf { it.matches(path, stamp, head) }
                ?: BlameCache(path, stamp, head).also { cache = it }
            fun current() = editor === active && !active.isDisposed && active.contentComponent.isShowing &&
                file.isValid && file.path == path && !repo.isDisposed && repo.currentRevision == head &&
                doc.modificationStamp == stamp && active.caretModel.logicalPosition.line == line

            val cached = lines[line]
            if (cached == null && canReuse) delay(CARET_DELAY_MS)
            if (!current()) return@launch
            val changes = ChangeListManager.getInstance(project)
            if (changes.isUnversioned(file) || changes.isIgnoredFile(file)) return@launch
            val blame = cached ?: run {
                val relative = VfsUtilCore.getRelativePath(file, repo.root, '/') ?: return@launch
                val snapshot = doc.immutableCharSequence
                val charset = file.charset
                val result = project.hintQuery(repo.root, GitCommand.BLAME, blameArguments(line, relative)) {
                    snapshot.toString().toByteArray(charset)
                } ?: return@launch
                ensureActive()
                if (!current()) return@launch
                val parsed = parseBlame(result) ?: return@launch
                lines[line] = parsed
                parsed
            }
            val renderer = InlineBlameRenderer(blame.text())
            inlay = active.inlayModel.addAfterLineEndElement(doc.getLineEndOffset(line), true, renderer)
            renderedHead = head
        }
    }

    override fun dispose() {
        job?.cancel()
        val old = inlay ?: return
        val app = ApplicationManager.getApplication()
        if (app.isDispatchThread) old.dispose() else app.invokeLater { if (old.isValid) old.dispose() }
    }
}
