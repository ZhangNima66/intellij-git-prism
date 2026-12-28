package io.github.zhangnima66.gitprism.log

import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import javax.swing.Icon
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ListCellRenderer
import javax.swing.SwingConstants

internal data class WorktreeRow(
    val name: String,
    val root: VirtualFile? = null,
    val branch: String = "",
    val icon: Icon? = null,
    val checked: Boolean = false,
)

internal fun worktreePopup(rows: List<WorktreeRow>, select: (VirtualFile?) -> Unit) =
    JBPopupFactory.getInstance().createPopupChooserBuilder(rows)
        .setRenderer(WorktreeRowRenderer(rows))
        .setNamerForFiltering { "${it.name} ${it.branch}" }
        .setAutoselectOnMouseMove(true)
        .setItemChosenCallback { select(it.root) }
        .createPopup()

internal fun nameColumnWidth(names: List<String>, limit: Int, measure: (String) -> Int) =
    (names.maxOfOrNull(measure) ?: 0).coerceAtMost(limit)

private class WorktreeRowRenderer(private val rows: List<WorktreeRow>) : ListCellRenderer<WorktreeRow> {
    private val icon = JLabel()
    private val check = JLabel("", SwingConstants.CENTER)
    private val name = JLabel()
    private val separator = JLabel("·", SwingConstants.CENTER)
    private val branch = JLabel()
    private val labels = listOf(icon, check, name, separator, branch)
    private val content = JPanel(BorderLayout()).apply {
        border = JBUI.Borders.empty(4, 8)
        val left = JPanel().also { panel ->
            panel.layout = javax.swing.BoxLayout(panel, javax.swing.BoxLayout.X_AXIS)
            panel.isOpaque = false
            for (label in labels.dropLast(1)) panel.add(label)
        }
        add(left, BorderLayout.WEST)
        add(branch, BorderLayout.CENTER)
        for (label in labels) label.putClientProperty("html.disable", true)
    }
    private var font: java.awt.Font? = null

    override fun getListCellRendererComponent(
        list: JList<out WorktreeRow>, value: WorktreeRow, index: Int, selected: Boolean, focused: Boolean,
    ): Component {
        if (font != list.font) {
            font = list.font
            val metrics = list.getFontMetrics(list.font)
            val width = nameColumnWidth(rows.filter { it.root != null }.map { it.name }, JBUI.scale(210), metrics::stringWidth)
            for ((label, size) in listOf(icon to JBUI.scale(16), check to JBUI.scale(20),
                name to width, separator to JBUI.scale(24))) {
                val fixed = Dimension(size, metrics.height)
                label.minimumSize = fixed
                label.preferredSize = fixed
                label.maximumSize = fixed
            }
        }
        content.background = if (selected) list.selectionBackground else list.background
        for (label in labels) {
            label.font = list.font
            label.foreground = if (selected) list.selectionForeground else list.foreground
        }
        icon.icon = value.icon
        check.text = if (value.checked) "✓" else ""
        name.text = value.name
        val all = value.root == null
        name.isVisible = !all
        separator.isVisible = !all
        branch.text = if (all) value.name else value.branch
        val metrics = list.getFontMetrics(list.font)
        branch.preferredSize = Dimension(metrics.stringWidth(branch.text).coerceAtMost(JBUI.scale(420)), metrics.height)
        content.toolTipText = value.root?.presentableUrl
        content.accessibleContext.accessibleName = "${check.text} ${value.name} ${value.branch}"
        return content
    }
}
