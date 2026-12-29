package io.github.zhangnima66.gitprism.diagnostics

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import io.github.zhangnima66.gitprism.sync.SynchronizationOutcome
import java.awt.BorderLayout
import java.awt.event.ActionEvent
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import javax.swing.AbstractAction
import javax.swing.Action
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JTable
import javax.swing.table.AbstractTableModel

internal class WorktreeDiagnosticsDialog(
    project: Project,
    private val request: (Boolean) -> Unit,
) : DialogWrapper(project, true, IdeModalityType.MODELESS) {
    private val summary = JBLabel()
    private val status = JBLabel()
    private val model = WorktreeTableModel()
    private val table = JBTable(model).apply {
        autoResizeMode = JTable.AUTO_RESIZE_OFF
        setCellSelectionEnabled(true)
        tableHeader.reorderingAllowed = false
        listOf(58, 105, 110, 94).forEachIndexed { index, width ->
            columnModel.getColumn(index).preferredWidth = JBUI.scale(width)
        }
    }
    private val details = JBTextArea(6, 0).apply {
        isEditable = false
        border = JBUI.Borders.empty(6)
    }
    private val refresh = object : AbstractAction("刷新") {
        override fun actionPerformed(e: ActionEvent) = request(false)
    }
    private val resync = object : AbstractAction("重新同步") {
        override fun actionPerformed(e: ActionEvent) = request(true)
    }
    @Volatile var busy = false
        private set

    init {
        title = "Git Prism 工作树诊断"
        setCancelButtonText("关闭")
        init()
    }

    override fun createActions(): Array<Action> = arrayOf(refresh, resync, cancelAction)

    override fun createCenterPanel(): JComponent = JPanel(BorderLayout(0, JBUI.scale(8))).apply {
        preferredSize = JBUI.size(920, 480)
        add(summary, BorderLayout.NORTH)
        add(JBScrollPane(table), BorderLayout.CENTER)
        add(JPanel(BorderLayout(0, JBUI.scale(6))).apply {
            add(JBLabel("仓库公共目录与文件监听"), BorderLayout.NORTH)
            add(JBScrollPane(details), BorderLayout.CENTER)
            add(status, BorderLayout.SOUTH)
        }, BorderLayout.SOUTH)
    }

    fun begin(synchronize: Boolean) {
        busy = true
        refresh.isEnabled = false
        resync.isEnabled = false
        window?.toFront()
        summary.text = if (synchronize) "正在重新同步并读取结果…" else "正在读取 Git 工作树与 IDEA 目录映射…"
        status.text = " "
        details.text = ""
        model.rows = emptyList()
        table.emptyText.text = "正在读取…"
    }

    fun finish(sync: Result<SynchronizationOutcome>?, report: Result<WorktreeDiagnostics>) {
        busy = false
        refresh.isEnabled = true
        resync.isEnabled = true
        val time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"))
        status.text = "$time    " + (sync?.fold(
            onSuccess = {
                when {
                    it.rescanRequired -> "同步未完成，扫描期间目录映射持续变化。"
                    it.applied -> "已写入 IDEA 目录映射。"
                    else -> "本次同步未写入目录映射。"
                }
            },
            onFailure = { "重新同步失败，${it.message ?: it.javaClass.simpleName}" },
        ) ?: "只读快照。刷新不改动映射，重新同步会应用最新差异。")
        table.emptyText.text = "没有可显示的工作树或映射"
        val snapshot = report.getOrElse {
            summary.text = "诊断刷新失败"
            details.text = it.message ?: it.javaClass.simpleName
            return
        }
        summary.text = snapshot.summary
        details.text = snapshot.details
        details.caretPosition = 0
        model.rows = snapshot.rows
        val metrics = table.getFontMetrics(table.font)
        val longest = snapshot.rows.maxOfOrNull { metrics.stringWidth(it.path) } ?: 0
        table.columnModel.getColumn(4).preferredWidth = maxOf(JBUI.scale(540), longest + JBUI.scale(24))
    }
}

private class WorktreeTableModel : AbstractTableModel() {
    private val columns = listOf("仓库", "Git 扫描", "IDEA 映射", "同步差异", "目录路径")
    var rows = emptyList<WorktreeRow>()
        set(value) {
            field = value
            fireTableDataChanged()
        }

    override fun getColumnCount() = columns.size
    override fun getColumnName(column: Int) = columns[column]
    override fun getRowCount() = rows.size
    override fun getValueAt(rowIndex: Int, columnIndex: Int): String = with(rows[rowIndex]) {
        when (columnIndex) {
            0 -> repository
            1 -> git
            2 -> mapping
            3 -> change
            else -> path
        }
    }
}
