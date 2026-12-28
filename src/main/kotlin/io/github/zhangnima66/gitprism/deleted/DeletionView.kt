package io.github.zhangnima66.gitprism.deleted

import com.intellij.openapi.Disposable
import com.intellij.openapi.editor.*
import com.intellij.openapi.editor.colors.EditorColors
import com.intellij.openapi.editor.event.CaretEvent
import com.intellij.openapi.editor.event.CaretListener
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.editor.ex.FoldingListener
import com.intellij.openapi.editor.highlighter.EditorHighlighter
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.Disposer
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import io.github.zhangnima66.gitprism.blame.BlameLine
import io.github.zhangnima66.gitprism.blame.InlineBlameRenderer
import io.github.zhangnima66.gitprism.ui.GitHintsSettings
import java.awt.*
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.awt.geom.Rectangle2D
import java.time.Instant
import java.time.ZoneId
import javax.swing.*

internal val LineCommit.title: String
    get() = "${Instant.ofEpochSecond(time).atZone(ZoneId.systemDefault()).toLocalDate()}   $author   ${hash.take(10)}   ${subject.take(90)}"

internal class Choice(val text: String, val choose: () -> Unit) {
    override fun toString() = text
}

internal fun choicesPopup(title: String, choices: List<Choice>): JBPopup =
    JBPopupFactory.getInstance().createPopupChooserBuilder(choices)
        .setTitle(title)
        .setNamerForFiltering { it.text }
        .setItemChosenCallback { choice -> choice.choose() }
        .createPopup()

/** One viewer, one block in the host document's layout, and the matching annotation column. */
internal class DeletionView(
    private val editor: EditorEx,
    private val deletion: Deletion,
    text: String,
    highlighter: EditorHighlighter,
    private val annotations: DeletionAnnotations,
    close: () -> Unit,
    history: () -> Unit,
) : EditorCustomElementRenderer, Disposable {
    private val gutter = editor.gutterComponentEx
    private val header = JPanel().apply { layout = BoxLayout(this, BoxLayout.X_AXIS) }
    private val panel = JPanel(null)
    private val factory = EditorFactory.getInstance()
    private val doc = factory.createDocument(text)
    private val viewer = factory.createViewer(doc, editor.project, EditorKind.PREVIEW) as EditorEx
    private var block: Inlay<*>? = null
    private var hint: Inlay<*>? = null
    private var closed = false
    private var selected = false
    private var codeWidth = 1
    private var padding: AnnotationPadding? = null
    private val height get() = editor.lineHeight * (deletion.lines.size + 1)

    init {
        try {
            configureViewer(highlighter)
            button("收起", close)
            button("全部记录", history)
        } catch (t: Throwable) {
            Disposer.dispose(this)
            throw t
        }
    }

    private fun configureViewer(highlighter: EditorHighlighter) {
        viewer.settings.apply {
            isLineNumbersShown = false
            setGutterIconsShown(false)
            isLineMarkerAreaShown = false
            isFoldingOutlineShown = false
            isRightMarginShown = false
            isUseSoftWraps = false
            isAdditionalPageAtBottom = false
            additionalLinesCount = 0
            additionalColumnsCount = 0
            isCaretRowShown = false
            isAnimatedScrolling = false
            setTabSize(editor.settings.getTabSize(editor.project))
        }
        viewer.setVerticalScrollbarVisible(false)
        viewer.setHorizontalScrollbarVisible(false)
        // EditorImpl converts each mouse press between content and gutter coordinates.
        // Detaching the gutter breaks caret placement and the anchor for drag selection.
        viewer.scrollPane.rowHeader.isVisible = false
        viewer.scrollPane.border = null
        viewer.setBorder(null)
        viewer.scrollPane.isWheelScrollingEnabled = false
        viewer.colorsScheme = viewer.createBoundColorSchemeDelegate(editor.colorsScheme).apply {
            setColor(EditorColors.CARET_ROW_COLOR, selectedBackground)
        }
        viewer.backgroundColor = removedBackground
        viewer.highlighter = highlighter
        viewer.caretModel.addCaretListener(object : CaretListener {
            override fun caretPositionChanged(event: CaretEvent) {
                if (event.oldPosition.line != event.newPosition.line) updateInline()
            }
        }, this)
        viewer.contentComponent.addFocusListener(object : FocusAdapter() {
            override fun focusGained(e: FocusEvent) { selected = true; updateInline() }
            override fun focusLost(e: FocusEvent) { selected = false; updateInline() }
        })
        panel.background = removedBackground
        header.background = editor.backgroundColor
        panel.add(header)
        panel.add(viewer.component)
        codeWidth = viewer.contentSize.width + JBUI.scale(12)
    }

    fun button(title: String, action: () -> Unit) {
        header.add(Box.createHorizontalStrut(JBUI.scale(10)))
        header.add(ActionLink().apply {
            alignmentY = Component.CENTER_ALIGNMENT
            text = title
            addActionListener { action() }
        })
    }

    fun setAuthors(authors: List<LineCommit>) {
        annotations.setAuthors(authors)
        padding?.fit(annotations.requiredWidth, editor)
        updateInline()
    }

    private fun updateInline() {
        if (closed) return
        hint?.dispose()
        hint = null
        viewer.settings.isCaretRowShown = selected
        val line = viewer.caretModel.logicalPosition.line
        val author = annotations.previous.getOrNull(line)
        if (selected && author != null && GitHintsSettings.blame) {
            val text = BlameLine(author.author, author.time, author.subject).text()
            hint = viewer.inlayModel.addAfterLineEndElement(doc.getLineEndOffset(line), true, InlineBlameRenderer(text))
        }
        codeWidth = maxOf(codeWidth, viewer.contentSize.width + JBUI.scale(12))
        if (block == null) {
            sizePopupContent()
        } else {
            block?.update()
            align()
        }
    }

    override fun calcWidthInPixels(inlay: Inlay<*>) = codeWidth
    override fun calcHeightInPixels(inlay: Inlay<*>) = height

    // The host owns both scroll axes. The real viewer is as wide as the longest line, including its hint.
    fun embed(gap: Int, padding: AnnotationPadding): Boolean {
        val source = editor.document
        val above = gap < source.lineCount
        val offset = if (above) source.getLineStartOffset(gap) else source.textLength
        block = editor.inlayModel.addBlockElement(offset, !above, above, 0, this) ?: return false
        updatePadding(padding)
        editor.contentComponent.add(panel)
        gutter.add(annotations)
        editor.scrollingModel.addVisibleAreaListener({ annotations.hideTooltip(); align() }, this)
        editor.foldingModel.addListener(object : FoldingListener {
            override fun onFoldProcessingEnd() = align()
        }, this)
        editor.addPropertyChangeListener({ event ->
            if (event.propertyName == EditorEx.PROP_FONT_SIZE_2D || event.propertyName == EditorEx.PROP_FONT_SIZE) {
                viewer.setFontSize(editor.colorsScheme.editorFontSize2D)
                codeWidth = viewer.contentSize.width + JBUI.scale(12)
                block?.update()
                align()
            }
        }, this)
        align()
        return true
    }

    fun updatePadding(padding: AnnotationPadding) {
        if (block == null) return
        this.padding = padding
        padding.fit(annotations.requiredWidth, editor)
        align()
    }

    override fun paint(inlay: Inlay<*>, g: Graphics2D, targetRegion: Rectangle2D, textAttributes: TextAttributes) {
        // Inlays above this one (for example Code Vision) can move without a scroll event.
        align()
    }

    private fun align() {
        if (closed || editor.isDisposed) return
        val inlay = block ?: return
        val bounds = inlay.bounds
        annotations.isVisible = bounds != null
        panel.isVisible = bounds != null
        if (bounds == null) return
        val visible = editor.scrollingModel.visibleArea
        val width = maxOf(codeWidth, editor.contentComponent.width, visible.x + visible.width)
        annotations.setBounds(gutter.annotationsAreaOffset, bounds.y, checkNotNull(padding).totalWidth, height)
        panel.setBounds(0, bounds.y, width, height)
        header.setBounds(visible.x, 0, visible.width, editor.lineHeight)
        viewer.component.setBounds(0, editor.lineHeight, width, height - editor.lineHeight)
    }

    fun reveal() {
        val top = block?.bounds?.y ?: return
        val area = editor.scrollingModel.visibleArea
        if (top < area.y || top + minOf(height, 4 * editor.lineHeight) > area.y + area.height) {
            editor.scrollingModel.scrollVertically((top - editor.lineHeight * 2).coerceAtLeast(0))
        }
    }

    private fun sizePopupContent() {
        val width = maxOf(codeWidth, JBUI.scale(540))
        panel.preferredSize = Dimension(width, height)
        annotations.preferredSize = Dimension(maxOf(JBUI.scale(178), annotations.requiredWidth), height)
        header.setBounds(header.x, 0, width, editor.lineHeight)
        viewer.component.setBounds(0, editor.lineHeight, width, height - editor.lineHeight)
        panel.revalidate()
        annotations.revalidate()
    }

    /** Deletions without an unambiguous location still get a complete read-only preview. */
    fun detached(gap: Int?): JBPopup {
        sizePopupContent()
        val scroll = JBScrollPane(panel).apply {
            setRowHeaderView(annotations)
            viewport.addChangeListener {
                annotations.hideTooltip()
                header.setLocation(viewport.viewPosition.x, 0)
            }
        }
        val width = annotations.preferredSize.width + panel.preferredSize.width + JBUI.scale(20)
        scroll.preferredSize = Dimension(minOf(width, JBUI.scale(860)), minOf(height + JBUI.scale(20), editor.lineHeight * 22))
        val body = JPanel(BorderLayout()).apply { add(scroll, BorderLayout.CENTER) }
        val location = if (gap == null) "位置不确定" else "L${gap + 1}"
        return JBPopupFactory.getInstance().createComponentPopupBuilder(body, viewer.contentComponent)
            .setTitle("已删除的代码 · $location · ${deletion.lines.size} 行").setMinSize(Dimension(JBUI.scale(400), JBUI.scale(122)))
            .setMovable(true).setResizable(true).setRequestFocus(true).createPopup()
    }

    override fun dispose() {
        closed = true
        annotations.hideTooltip()
        block?.dispose()
        panel.parent?.remove(panel)
        annotations.parent?.remove(annotations)
        if (!viewer.isDisposed) factory.releaseEditor(viewer)
        if (!editor.isDisposed) {
            editor.contentComponent.repaint()
            gutter.repaint()
        }
    }
}
