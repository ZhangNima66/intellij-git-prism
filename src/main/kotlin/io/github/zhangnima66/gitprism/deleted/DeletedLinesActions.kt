package io.github.zhangnima66.gitprism.deleted

import com.intellij.codeInsight.hint.HintManager
import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.EditorGutter
import com.intellij.openapi.editor.EditorKind
import com.intellij.openapi.editor.TextAnnotationGutterProvider
import com.intellij.openapi.editor.impl.EditorGutterListener
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.editor.ex.EditorGutterComponentEx
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.openapi.vcs.ProjectLevelVcsManager
import com.intellij.openapi.vcs.actions.ActiveAnnotationGutter
import com.intellij.openapi.vcs.actions.AnnotateToggleAction
import com.intellij.openapi.vcs.annotate.AnnotationGutterActionProvider
import com.intellij.openapi.vcs.annotate.FileAnnotation
import com.intellij.openapi.vfs.VfsUtilCore
import git4idea.GitVcs
import git4idea.repo.GitRepositoryManager
import kotlinx.coroutines.*
import java.awt.datatransfer.StringSelection
import javax.swing.Icon

internal fun copyRevision(commit: LineCommit) {
    CopyPasteManager.getInstance().setContents(StringSelection(commit.hash))
}

// Native annotation actions resolve a document line, which does not exist for a deleted row.
internal fun deletionAnnotationActions(
    commit: LineCommit?,
    close: () -> Unit,
    diff: (LineCommit) -> Unit,
    jump: (LineCommit) -> Unit,
    history: () -> Unit,
) = buildList<AnAction> {
    fun item(text: String, icon: Icon? = null, run: () -> Unit) {
        add(object : DumbAwareAction(text, null, icon) {
            override fun actionPerformed(e: AnActionEvent) = run()
        })
    }
    item("Close Annotations", run = close)
    if (commit != null) {
        item("Show Diff", AllIcons.Actions.Diff) { diff(commit) }
        item("Show in Git Log") { jump(commit) }
        item("Copy Revision Number", AllIcons.Actions.Copy) { copyRevision(commit) }
    }
    add(Separator.getInstance())
    item("Deleted Lines History…", run = history)
}

private fun AnActionEvent.mainEditor(): EditorEx? {
    val editor = (getData(EditorGutter.KEY) as? EditorGutterComponentEx)?.editor
        ?: getData(CommonDataKeys.EDITOR) as? EditorEx ?: return null
    return editor.takeIf { !it.isDisposed && it.editorKind == EditorKind.MAIN_EDITOR && it.virtualFile?.isInLocalFileSystem == true }
}

// The action installed by the annotation provider carries this editor's actual FileAnnotation.
internal fun EditorEx.nativeAnnotation(): FileAnnotation? {
    if (isDisposed || !gutter.isAnnotationsShown) return null
    return gutter.textAnnotations.firstNotNullOfOrNull { column ->
        column.getPopupActions(0, this).orEmpty().filterIsInstance<DeletedLinesHistory>()
            .firstOrNull { it.annotation.file == virtualFile }?.annotation
    }
}

private val waiting = Key.create<Boolean>("io.github.zhangnima66.gitprism.deleted.waiting")
private val sessionKey = Key.create<DeletedLinesGutter>("io.github.zhangnima66.gitprism.deleted.session")
private fun EditorEx.session() = getUserData(sessionKey)

// In this gutter only, choosing plain Annotate drops the extra columns and keeps native blame.
internal class PlainAnnotationProvider : AnnotateToggleAction.Provider {
    override fun isEnabled(e: AnActionEvent) =
        e.place == ActionPlaces.EDITOR_GUTTER_POPUP && e.mainEditor()?.session() != null

    override fun isSuspended(e: AnActionEvent) = false
    override fun isAnnotated(e: AnActionEvent) = false

    override fun perform(e: AnActionEvent, selected: Boolean) {
        val editor = e.mainEditor() ?: return
        if (selected) editor.session()?.close()
        else editor.gutter.closeTextAnnotations(editor.gutter.textAnnotations.filterIsInstance<ActiveAnnotationGutter>())
    }
}

/** Let IDEA handle the initial annotation, including its caches and warnings. */
internal class AnnotateIncludingDeletedAction : DumbAwareAction(), Toggleable {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val editor = e.mainEditor()
        val project = editor?.project
        e.presentation.isEnabledAndVisible = project != null && editor.virtualFile?.let {
            ProjectLevelVcsManager.getInstance(project).getVcsFor(it) is GitVcs
        } == true
        if (!e.presentation.isVisible) return
        val native = e.actionManager.getAction("Annotate") ?: return
        val state = e.updateSession.presentation(native)
        e.presentation.isVisible = state.isVisible
        e.presentation.isEnabled = state.isEnabled
        Toggleable.setSelected(e.presentation, editor?.session() != null)
    }

    override fun actionPerformed(e: AnActionEvent) {
        val editor = e.mainEditor() ?: return
        val service = editor.project?.service<DeletedLinesService>() ?: return
        val native = ActionManager.getInstance().getAction("Annotate") as? ToggleAction ?: return
        if (editor.session() != null) {
            native.setSelected(e, false)
            return
        }
        if (editor.nativeAnnotation() == null) native.setSelected(e, true)
        service.enable(editor)
    }
}

internal class DeletedLinesActions : AnnotationGutterActionProvider {
    override fun createAction(annotation: FileAnnotation): AnAction {
        if (annotation.vcsKey != GitVcs.getKey() || annotation.file?.isInLocalFileSystem != true) return DefaultActionGroup()
        return DeletedLinesHistory(annotation)
    }
}

private class DeletedLinesHistory(val annotation: FileAnnotation) : DumbAwareAction("Deleted Lines History…") {
    override fun getActionUpdateThread() = ActionUpdateThread.EDT
    override fun update(e: AnActionEvent) {
        val session = e.mainEditor()?.session()
        e.presentation.isVisible = session != null
        e.presentation.isEnabled = session != null && !session.loading
        e.presentation.text = if (session?.loading == true) "Loading Deleted Lines…" else "Deleted Lines History…"
    }
    override fun actionPerformed(e: AnActionEvent) { e.mainEditor()?.session()?.showHistory() }
}

@Service(Service.Level.PROJECT)
internal class DeletedLinesService(private val project: Project, private val scope: CoroutineScope) : Disposable {
    fun enable(editor: EditorEx) {
        if (editor.session() != null || editor.getUserData(waiting) == true) return
        val file = editor.virtualFile ?: return
        editor.putUserData(waiting, true)
        scope.launch(Dispatchers.EDT) {
            try {
                val annotation = editor.nativeAnnotation() ?: awaitAnnotation(editor) ?: return@launch
                if (editor.isDisposed || project.isDisposed || annotation.isClosed) return@launch
                val repo = GitRepositoryManager.getInstance(project).getRepositoryForFileQuick(file)
                val head = repo?.currentRevision
                val path = repo?.let { VfsUtilCore.getRelativePath(file, it.root, '/') }
                if (repo == null || head == null || path == null) {
                    HintManager.getInstance().showInformationHint(editor, "当前文件没有可查询的 Git 历史")
                    return@launch
                }
                val session = DeletedLinesGutter(editor, repo, head, path, scope, annotation)
                Disposer.register(this@DeletedLinesService, session)
                editor.putUserData(sessionKey, session)
                Disposer.register(session) { editor.putUserData(sessionKey, null) }
                session.start()
            } finally {
                editor.putUserData(waiting, null)
            }
        }
    }

    // No polling while Git4Idea is loading. The gutter notification arrives during column
    // registration, so resume on the next EDT turn, after the menu has been assembled.
    private suspend fun awaitAnnotation(editor: EditorEx): FileAnnotation? {
        if (editor.isDisposed) return null
        val listener = Disposer.newDisposable()
        val added = CompletableDeferred<Unit>()
        try {
            editor.gutterComponentEx.addEditorGutterListener(object : EditorGutterListener {
                override fun textAnnotationAdded(provider: TextAnnotationGutterProvider) { added.complete(Unit) }
            }, listener)
            withTimeoutOrNull(30_000) { added.await() } ?: return null
            yield()
            return editor.nativeAnnotation()
        } finally {
            Disposer.dispose(listener)
        }
    }

    override fun dispose() = Unit
}
