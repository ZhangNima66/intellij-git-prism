package io.github.zhangnima66.gitprism.log

import com.intellij.dvcs.repo.VcsRepositoryManager
import com.intellij.dvcs.repo.VcsRepositoryMappingListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vcs.FilePath
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.JBColor
import com.intellij.vcs.log.VcsLogFilterCollection
import com.intellij.vcs.log.data.VcsLogData
import com.intellij.vcs.log.impl.VcsLogUiProperties
import com.intellij.vcs.log.ui.MainVcsLogUi
import com.intellij.vcs.log.ui.VcsLogColorManager
import com.intellij.vcs.log.ui.VcsLogColorManagerFactory
import com.intellij.vcs.log.ui.render.RootCell
import com.intellij.vcs.log.ui.table.RootCellRenderer
import java.awt.Color
import java.awt.Component
import java.awt.Insets
import javax.swing.JTable
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.table.TableCellRenderer
import javax.swing.table.TableColumn

// IDEA 263 light/dark pairs for repository dots and expanded Log column backgrounds.
internal object WorktreePalette {
    private val dots = listOf(
        JBColor(0xFF6285, 0x865762), JBColor(0x89C398, 0x436946), JBColor(0x6D5FF3, 0x5B53AF),
        JBColor(0xF2B181, 0x825845), JBColor(0x32E0D9, 0x389895), JBColor(0xFED277, 0x826A41),
        JBColor(0xF95CFF, 0x88458A), JBColor(0xBE906D, 0x947259), JBColor(0x4FF2B7, 0x178E63),
        JBColor(0xA177F4, 0x583D7A), JBColor(0x3FB3B8, 0x227985), JBColor(0xB979B9, 0x875887),
        JBColor(0xECCA88, 0x8C7B58), JBColor(0xC9CCD6, 0x5A5D6B),
    )
    private val backgrounds = listOf(
        JBColor(0xFFE3EA, 0x603239), JBColor(0xE3F7E7, 0x375239), JBColor(0xE3E1F7, 0x383275),
        JBColor(0xFFEFE3, 0x614438), JBColor(0xD5ECEB, 0x1D4D4A), JBColor(0xFFF5DB, 0x5E4D33),
        JBColor(0xFEE4FF, 0x562B58), JBColor(0xE8E2DD, 0x624E3F), JBColor(0xD5F2E8, 0x0D573C),
        JBColor(0xEFE5FF, 0x3B3147), JBColor(0xDAF4F5, 0x204145), JBColor(0xECE0EC, 0x503250),
        JBColor(0xFDF0D7, 0x594D36), JBColor(0xEBECF0, 0x494B57),
    )

    fun color(slot: Int, expanded: Boolean = false): Color = if (expanded) backgrounds[slot] else dots[slot]
}

// Only the renderer sees this view. Grouping compares the current cell with the original previous cell.
internal class DisplayPath(private val original: FilePath, private val label: String) : FilePath by original {
    override fun getName() = label
    override fun hashCode() = original.hashCode()
    override fun equals(other: Any?) = original == (if (other is DisplayPath) other.original else other)
}

internal fun pathsForWidth(all: List<FilePath>, selectedPath: String?): List<FilePath> {
    if (selectedPath == null) return all
    val selected = all.firstOrNull { it is DisplayPath && it.path == selectedPath } ?: return all
    return listOf(selected)
}

internal fun labelPadding(original: Insets, extraWidth: Int): Insets {
    val side = extraWidth / 2
    return Insets(original.top, side, original.bottom, side)
}

private val logColors = UiFeature("Git Log colors")
private val logColumn = UiFeature("Git Log root column")
private val logStyles = UiFeature("Git Log style refresh")
private val filterWidth = UiFeature("Git Log selected root width")

/** Keep the last native dimensions. IDEA can fail after already changing the renderer or the min/max widths. */
internal class RootColumnDisplay(
    private val column: TableColumn,
    private val renderer: TableCellRenderer,
    private val updateWidth: () -> Unit,
) {
    private val original = column.cellRenderer
    private class Widths(column: TableColumn) {
        val min = column.minWidth
        val max = column.maxWidth
        val width = column.width
        val preferred = column.preferredWidth
    }
    private var native: Widths? = null

    fun show(enabled: Boolean) {
        if (column.cellRenderer === original) {
            if (!enabled) return
            native = Widths(column)
        } else if (column.cellRenderer !== renderer) return
        withRollback(::restore) {
            column.cellRenderer = if (enabled) renderer else original
            updateWidth()
            // IDEA sets min before max, so Swing clamps a growing column to its previous maximum.
            column.minWidth = column.preferredWidth
            if (!enabled) native = null
        }
    }

    fun restore() {
        val widths = native ?: return
        native = null
        if (column.cellRenderer !== renderer && column.cellRenderer !== original) return
        column.cellRenderer = original
        column.minWidth = 0
        column.maxWidth = widths.max
        column.minWidth = widths.min
        column.preferredWidth = widths.preferred
        column.width = widths.width
    }
}

internal class WorktreeLogColumn(
    private val ui: MainVcsLogUi,
    private val data: VcsLogData,
    private val native: VcsLogColorManager,
) : VcsLogColorManager by native {
    val lifetime = Disposer.newCheckedDisposable(ui)
    var styles: Map<VirtualFile, WorktreeStyle> = emptyMap()
        private set
    private var paths: Map<String, DisplayPath> = emptyMap()
    private var slots: Map<String, Int> = emptyMap()
    private var selectedPath: String? = null
    private var display: RootColumnDisplay? = null
    private var colors: LogRootColors? = null

    private fun selectedRootPath() =
        ui.filterUi.filters[VcsLogFilterCollection.ROOT_FILTER]?.roots?.singleOrNull()?.path

    fun install() {
        withRollback({ Disposer.dispose(lifetime) }) {
            Disposer.register(lifetime, Disposable { logColumn.attempt { display?.restore() } })
            Disposer.register(lifetime, Disposable { logColors.attempt { colors?.release() } })
            data.project.messageBus.connect(lifetime).subscribe(
                VcsRepositoryManager.VCS_REPOSITORY_MAPPING_UPDATED,
                VcsRepositoryMappingListener {
                    ApplicationManager.getApplication().invokeLater {
                        if (!lifetime.isDisposed && !data.project.isDisposed) refresh()
                    }
                },
            )
            colors = logColors.attempt { LogRootColors.acquire(native) }
            display = logColumn.attempt { createDisplay() }
            refresh()
        }
    }

    private fun createDisplay(): RootColumnDisplay? {
        val table = ui.table
        val column = table.rootColumn
        val original = column.cellRenderer as? RootCellRenderer ?: return null
        val constructor = original.javaClass.getConstructor(VcsLogUiProperties::class.java, VcsLogColorManager::class.java)
        val properties = ui.properties
        val renderer = WorktreeRenderer(properties, native, constructor.newInstance(properties, this), original,
            ::display, ::disableDisplay)
        filterWidth.attempt {
            ui.filterUi.addFilterListener {
                if (!lifetime.isDisposed && display != null) {
                    val next = filterWidth.attempt { selectedRootPath() }
                    if (next != selectedPath) {
                        selectedPath = next
                        updateDisplay { it.show(paths.isNotEmpty()) }
                    }
                }
            }
            selectedPath = selectedRootPath()
        }
        return RootColumnDisplay(column, renderer, table::rootColumnUpdated)
    }

    private fun refresh() {
        val next = logStyles.attempt { worktreeStyles(data.project, data.logProviders.keys) }
        styles = next.orEmpty()
        slots = styles.entries.associate { it.key.path to it.value.slot }
        // A local lookup failure must not clear the shared palette of another tab.
        if (next != null) logColors.attempt { colors?.apply(slots) }
        updateDisplay { column ->
            val names = styles.entries.associate { it.key.path to it.value.name }
            paths = native.paths.mapNotNull { path ->
                names[path.path]?.let { path.path to DisplayPath(path, it) }
            }.toMap()
            column.show(paths.isNotEmpty())
        }
    }

    private fun updateDisplay(update: (RootColumnDisplay) -> Unit) {
        val current = display ?: return
        if (logColumn.attempt { update(current) } == null) disableDisplay()
    }

    private fun disableDisplay() {
        val current = display ?: return
        display = null
        logColumn.attempt { current.restore() }
    }

    private fun display(path: FilePath): FilePath = paths[path.path] ?: path

    // IDEA checks root count before measuring labels. A filtered multi-root log still needs its stripe.
    override fun hasMultiplePaths() = native.hasMultiplePaths()
    override fun getPaths() = pathsForWidth(native.paths.map(::display), selectedPath)
    override fun getRootColor(root: VirtualFile): Color =
        styles[root]?.let { WorktreePalette.color(it.slot) } ?: native.getRootColor(root)

    override fun getPathColor(path: FilePath, colorSpace: String): Color =
        slots[path.path]?.let { WorktreePalette.color(it, colorSpace == VcsLogColorManagerFactory.ROOT_OPENED_STATE) }
            ?: native.getPathColor(path, colorSpace)
}

// The table casts to RootCellRenderer for sizing. Keep IDEA's renderer for stripes, mouse handling and tooltips.
internal class WorktreeRenderer(
    properties: VcsLogUiProperties, native: VcsLogColorManager,
    private val renderer: RootCellRenderer, private val original: TableCellRenderer,
    private val displayPath: (FilePath) -> FilePath, private val onFailure: () -> Unit,
) : RootCellRenderer(properties, native) {
    private var failed = false

    private inline fun <T : Any> render(action: () -> T): T? {
        if (failed) return null
        logColumn.attempt(action)?.let { return it }
        failed = true
        // JTable can still be measuring or painting the current row.
        SwingUtilities.invokeLater { onFailure() }
        return null
    }

    // The table updates only its installed renderer when the user expands/collapses the column.
    // Refresh the delegate before measurement so the painted text gets the same native insets.
    override fun getColumnWidth(): Int = render {
        renderer.updateInsets()
        // IDEA 263 measures the widest label plus two spaces. Split that allowance
        // across both sides, keeping all rows aligned and the native width unchanged.
        val space = renderer.getFontMetrics(UIManager.getFont("Table.font")).stringWidth("  ")
        renderer.ipad = labelPadding(renderer.ipad, space)
        renderer.columnWidth
    } ?: super.getColumnWidth()

    override fun getCellController() = renderer.getCellController()
    override fun getTableCellRendererComponent(
        table: JTable, value: Any?, selected: Boolean, focused: Boolean, row: Int, column: Int,
    ): Component = render {
        val display = when (value) {
            is RootCell.RealCommit -> RootCell.RealCommit(value.path?.let(displayPath))
            is RootCell.NewCommit -> RootCell.NewCommit(value.includedPaths.map(displayPath))
            else -> value
        }
        renderer.getTableCellRendererComponent(table, display, selected, focused, row, column)
    } ?: original.getTableCellRendererComponent(table, value, selected, focused, row, column)
}
