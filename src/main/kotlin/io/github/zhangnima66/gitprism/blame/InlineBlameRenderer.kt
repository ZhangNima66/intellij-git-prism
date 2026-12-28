package io.github.zhangnima66.gitprism.blame

import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorCustomElementRenderer
import com.intellij.openapi.editor.Inlay
import com.intellij.openapi.editor.colors.EditorFontType
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.util.ui.UIUtil
import java.awt.Font
import java.awt.Graphics2D
import java.awt.geom.Rectangle2D

internal class InlineBlameRenderer(text: String) : EditorCustomElementRenderer {
    // Report the entire label width so IDEA can scroll to its end on long lines.
    private val label = "   $text"

    private fun font(editor: Editor): Font {
        val scheme = editor.colorsScheme
        val editorFont = scheme.getFont(EditorFontType.ITALIC)
        return if (editorFont.canDisplayUpTo(label) < 0) editorFont
        else Font(Font.MONOSPACED, Font.ITALIC, scheme.editorFontSize)
    }

    override fun calcWidthInPixels(inlay: Inlay<*>): Int =
        inlay.editor.contentComponent.getFontMetrics(font(inlay.editor)).stringWidth(label).coerceAtLeast(1)

    override fun paint(inlay: Inlay<*>, g: Graphics2D, targetRegion: Rectangle2D, textAttributes: TextAttributes) {
        val editor = inlay.editor
        val copy = g.create() as Graphics2D
        try {
            copy.font = font(editor)
            copy.color = editor.colorsScheme.getAttributes(DefaultLanguageHighlighterColors.INLAY_TEXT_WITHOUT_BACKGROUND)
                ?.foregroundColor ?: UIUtil.getContextHelpForeground()
            copy.drawString(label, targetRegion.x.toFloat(), targetRegion.y.toFloat() + editor.ascent)
        } finally {
            copy.dispose()
        }
    }
}
