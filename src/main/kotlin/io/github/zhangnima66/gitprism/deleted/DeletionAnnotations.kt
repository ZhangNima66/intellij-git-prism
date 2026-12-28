package io.github.zhangnima66.gitprism.deleted

import com.intellij.ide.IdeTooltip
import com.intellij.ide.IdeTooltipManager
import com.intellij.ide.TooltipEvent
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.TextAnnotationGutterProvider
import com.intellij.openapi.editor.colors.EditorColors
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.editor.ex.EditorSettingsExternalizable
import com.intellij.openapi.ui.popup.Balloon
import com.intellij.openapi.vcs.VcsBundle
import com.intellij.openapi.vcs.actions.ActiveAnnotationGutter
import com.intellij.openapi.vcs.actions.AnnotationsSettings
import com.intellij.openapi.vcs.annotate.AnnotationTooltipBuilder
import com.intellij.openapi.vcs.annotate.FileAnnotation
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.ColorUtil
import com.intellij.ui.HintHint
import com.intellij.ui.JBColor
import com.intellij.ui.PopupHandler
import com.intellij.util.text.DateFormatUtil
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import git4idea.GitRevisionNumber
import git4idea.commands.GitCommand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.zhangnima66.gitprism.git.hintQuery
import java.awt.*
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.Date
import javax.swing.JComponent
import javax.swing.SwingUtilities
import javax.swing.event.HyperlinkEvent

/** Snapshot the native order once, without running another history query. */
internal class AnnotationScale(annotation: FileAnnotation, changes: List<Deletion>) {
    private val order = annotation.revisionsOrderProvider?.orderedRevisions
        ?.map { group -> group.map { it.asString() } }.orEmpty()
    private val times: List<Long>
    init {
        val dates = changes.associate { it.commit.hash to it.commit.time }.toMutableMap()
        for (revision in annotation.revisions.orEmpty()) {
            dates.putIfAbsent(revision.revisionNumber.asString(), revision.revisionDate.time / 1000)
        }
        times = order.map { row -> row.firstNotNullOfOrNull { dates[it] } ?: 0 }
    }

    fun background(editor: EditorEx, commit: LineCommit): Color {
        val colors = AnnotationsSettings.getInstance().getOrderedColors(editor.colorsScheme)
        if (colors.isEmpty()) return editor.backgroundColor
        return colors[colorIndex(commit, order, times, colors.size)]
    }
}

internal val removedBackground = JBColor(0xFFF0F0, 0x402F31)
internal val selectedBackground = JBColor(0xFFE2E2, 0x533637)

/** Extend native backgrounds up to the widest historical label, before the deletion counts.
 * Keep the width stable when switching records. IDEA closes this filler with the other columns. */
internal class AnnotationPadding(native: ActiveAnnotationGutter, private val nativeWidth: Int) :
    ActiveAnnotationGutter by native, TextAnnotationGutterProvider.Filler {
    var totalWidth = nativeWidth
        private set

    fun fit(required: Int, editor: EditorEx) {
        if (required <= totalWidth) return
        totalWidth = required
        editor.gutterComponentEx.revalidateMarkup()
    }

    override fun getWidth() = totalWidth - nativeWidth
    override fun useMargin() = false
    override fun getLineText(line: Int, editor: Editor): String? = null
    override fun getPopupActions(line: Int, editor: Editor) = emptyList<AnAction>()
    override fun gutterClosed() = Unit
}

internal fun annotationInk(ink: Color, background: Color): Color {
    val target = if (ColorUtil.calculateContrastRatio(Color.WHITE, background) >
        ColorUtil.calculateContrastRatio(Color.BLACK, background)) Color.WHITE else Color.BLACK
    for (step in 0..10) {
        val candidate = ColorUtil.mix(ink, target, step / 10.0)
        if (ColorUtil.calculateContrastRatio(candidate, background) >= 4.5) return candidate
    }
    return target
}

/** A companion column for the block inlay. Its rows are not document line numbers. */
internal class DeletionAnnotations(
    private val editor: EditorEx,
    private val deletion: Deletion,
    scale: AnnotationScale,
    private val scope: CoroutineScope,
    private val root: VirtualFile,
    private val jump: (LineCommit) -> Unit,
    private val diff: (LineCommit) -> Unit,
    history: () -> Unit,
) : JComponent() {
    private val headerColor = scale.background(editor, deletion.commit)
    private val ink = editor.colorsScheme.getColor(EditorColors.ANNOTATIONS_COLOR) ?: editor.colorsScheme.defaultForeground
    private val foregrounds = mutableMapOf<Color, Color>()
    private val dates = mutableMapOf<Long, String>()
    private val left = JBUI.scale(8)
    private var authorX = 0
    private var authorWidth = 0
    val requiredWidth get() = authorX + authorWidth + JBUI.scale(4)
    private var colors = emptyMap<Long, Color>()
    private var hover: Job? = null
    private var hoverRow = -1
    private var tooltip: IdeTooltip? = null
    private val details = linkedMapOf<String, String>()
    var previous = emptyList<LineCommit>()
        private set

    private fun measure(commit: LineCommit) {
        val metrics = getFontMetrics(font)
        val date = dates.getOrPut(commit.time) { FileAnnotation.formatDate(Date(commit.time * 1000)) }
        authorX = maxOf(authorX, left + metrics.stringWidth(date) + JBUI.scale(6))
        authorWidth = maxOf(authorWidth, metrics.stringWidth(commit.author))
    }

    fun setAuthors(authors: List<LineCommit>) {
        previous = authors
        val commits = authors.distinctBy { it.hash }
        commits.forEach(::measure)
        val ordered = commits.map { it.time }.distinct().sortedDescending()
        colors = ordered.mapIndexed { i, time ->
            time to ColorUtil.mix(JBColor(0xF1AAAA, 0x793C43), removedBackground, i.toDouble() / ordered.size)
        }.toMap()
        repaint()
    }

    init {
        font = JBFont.regular()
        measure(deletion.commit)
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        val mouse = object : MouseAdapter() {
            override fun mouseMoved(e: MouseEvent) {
                val row = e.y / editor.lineHeight
                if (row == hoverRow) return
                hover?.cancel()
                val commit = deletion.commitAt(row, previous) ?: return
                hoverRow = row
                val point = e.point
                hover = scope.launch {
                    delay(EditorSettingsExternalizable.getInstance().tooltipsDelay.toLong())
                    if (!isShowing) return@launch
                    val html = details[commit.hash] ?: loadDetails(commit)
                    if (isShowing && row == hoverRow) showTooltip(commit, html, point)
                }
            }

            override fun mouseExited(e: MouseEvent) {
                // Leave a visible tooltip under IDEA's control so the pointer can reach its links.
                hoverRow = -1
                hover?.cancel()
            }

            override fun mousePressed(e: MouseEvent) = hideTooltip()

            override fun mouseClicked(e: MouseEvent) {
                if (e.isPopupTrigger || !SwingUtilities.isLeftMouseButton(e)) return
                val commit = deletion.commitAt(e.y / editor.lineHeight, previous) ?: return
                if (e.isMetaDown || e.isControlDown) copyRevision(commit)
                else if (e.isShiftDown) diff(commit)
                else jump(commit)
            }
        }
        addMouseListener(mouse)
        addMouseMotionListener(mouse)
        addMouseListener(object : PopupHandler() {
            override fun invokePopup(component: Component, x: Int, y: Int) {
                val commit = deletion.commitAt(y / editor.lineHeight, previous)
                val actions = deletionAnnotationActions(commit, editor.gutter::closeAllAnnotations, diff, jump, history)
                val menu = ActionManager.getInstance()
                    .createActionPopupMenu("GitPrism.DeletionAnnotation", DefaultActionGroup(actions))
                menu.component.show(component, x, y)
            }
        })
    }

    fun hideTooltip() {
        hoverRow = -1
        hover?.cancel()
        replaceTooltip(null)
    }

    private fun replaceTooltip(next: IdeTooltip?) {
        val current = tooltip
        tooltip = next
        current?.hide()
        if (next != null) IdeTooltipManager.getInstance().show(next, true)
    }

    private suspend fun loadDetails(commit: LineCommit): String {
        val project = checkNotNull(editor.project)
        val rows = project.hintQuery(root, GitCommand.SHOW, detailsArguments(commit))
        val email = rows?.firstOrNull().orEmpty()
        val author = if (email.isBlank()) commit.author else "${commit.author} <$email>"
        val message = rows?.drop(1)?.joinToString("\n")?.trimEnd().orEmpty().ifBlank { commit.subject }
        val text = AnnotationTooltipBuilder(project, true).apply {
            appendRevisionLine(GitRevisionNumber(commit.hash)) {
                """<a href="log">${commit.hash}</a>"""
            }
            appendLine(VcsBundle.message("commit.description.tooltip.author", author))
            appendLine(VcsBundle.message("commit.description.tooltip.date", DateFormatUtil.formatDateTime(Date(commit.time * 1000))))
            appendCommitMessageBlock(message)
        }.toString()
        if (rows != null) {
            if (details.size >= 16) details.remove(details.keys.first())
            details[commit.hash] = text
        }
        return text
    }

    private fun showTooltip(commit: LineCommit, html: String, point: Point) {
        val hint = HintHint(this, point).setAwtTooltip(true).setContentActive(true)
        val pane = IdeTooltipManager.initPane(html, hint, rootPane.layeredPane)
        pane.addHyperlinkListener { event ->
            if (event.eventType != HyperlinkEvent.EventType.ACTIVATED || event.description != "log") return@addHyperlinkListener
            hideTooltip()
            jump(commit)
        }
        // IDEA also requests a hide without an input event on moves within a custom gutter.
        // Keep the hint during that transfer, but allow explicit hides and outside clicks.
        val tip = object : IdeTooltip(this, point, pane, commit.hash) {
            override fun canAutohideOn(event: TooltipEvent) =
                tooltip !== this || event.action != null || event.inputEvent != null && !event.isIsEventInsideBalloon

            override fun canBeDismissedOnTimeout() = false
        }.setHint(true).setPreferredPosition(Balloon.Position.below).setRequestFocus(false)
        replaceTooltip(tip)
    }

    override fun paintComponent(g: Graphics) {
        super.paintComponent(g)
        val h = editor.lineHeight
        val metrics = g.fontMetrics
        val base = (h - metrics.height) / 2 + metrics.ascent
        val clip = g.clipBounds ?: Rectangle(0, 0, width, height)
        val first = maxOf(0, clip.y / h)
        val last = minOf(deletion.lines.size, (clip.y + clip.height - 1) / h)
        for (row in first..last) {
            val y = row * h
            val commit = deletion.commitAt(row, previous)
            val bg = if (row == 0) headerColor else colors[commit?.time] ?: removedBackground
            g.color = bg
            g.fillRect(0, y, width, h)
            if (commit == null) continue
            g.color = foregrounds.getOrPut(bg) { annotationInk(ink, bg) }
            g.drawString(dates.getValue(commit.time), left, y + base)
            g.drawString(commit.author, authorX, y + base)
        }
    }
}
