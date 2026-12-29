package io.github.zhangnima66.gitprism.log

import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.vcs.FilePath
import com.intellij.openapi.vcs.LocalFilePath
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightVirtualFile
import com.intellij.vcs.log.VcsLogFilterCollection
import com.intellij.vcs.log.impl.MainVcsLogUiProperties
import com.intellij.vcs.log.ui.VcsLogColorManager
import com.intellij.vcs.log.ui.filter.FileFilterModel
import com.intellij.vcs.log.ui.render.RootCell
import com.intellij.vcs.log.ui.table.RootCellRenderer
import com.intellij.vcs.log.visible.filters.VcsLogFilterObject
import java.awt.Color
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.concurrent.CancellationException
import javax.swing.JTable
import javax.swing.SwingUtilities
import javax.swing.table.TableCellRenderer
import kotlin.test.*

class WorktreeFilterTest {
    private val primary = LightVirtualFile("z-app")
    private val linked = LightVirtualFile("a-task")
    private val other = LightVirtualFile("lib")
    private val styles = linkedMapOf<VirtualFile, WorktreeStyle>(
        primary to WorktreeStyle("primary", 1), linked to WorktreeStyle("task", 5),
    )
    private val properties = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(MainVcsLogUiProperties::class.java)) { _, method, _ ->
        when (method.name) {
            "getRecentlyFilteredGroups" -> emptyList<List<String>>()
            "getFilterValues", "saveFilterValues" -> null
            "exists" -> false
            else -> error(method.name)
        }
    } as MainVcsLogUiProperties
    private val colors = object : VcsLogColorManager {
        override fun getPaths() = emptyList<FilePath>()
        override fun hasMultiplePaths() = true
        override fun getPathColor(path: FilePath, colorSpace: String) = Color.GRAY
        override fun getRootColor(root: VirtualFile) = styles[root]?.let { WorktreePalette.color(it.slot) } ?: Color.GRAY
    }
    private val model = FileFilterModel(setOf(primary, linked, other), properties, null)
    private fun popup() = WorktreePathsPopup(properties, model, colors) { styles }

    @Test
    fun `file paths retain native text and root and current branch filters`() {
        val root = VcsLogFilterObject.fromRoot(linked)
        val branch = VcsLogFilterObject.fromBranch("HEAD")
        val file = object : FilePath by LocalFilePath("/a-task/src/File.kt", false) {
            override fun getVirtualFile() = null
            override fun getVirtualFileParent() = linked
        }
        val path = VcsLogFilterObject.fromPaths(listOf(file))
        val filters = VcsLogFilterObject.collection(root, branch, path)
        assertEquals(popup().getText(VcsLogFilterObject.collection(path)), popup().getText(filters))
        assertSame(linked, filters[VcsLogFilterCollection.ROOT_FILTER]!!.roots.single())
        assertSame(file, filters[VcsLogFilterCollection.STRUCTURE_FILTER]!!.files.single())
        assertSame(branch, filters[VcsLogFilterCollection.BRANCH_FILTER])
    }

    @Test
    fun `a failed column paint immediately delegates unchanged native cells and detaches once after paint`() {
        var attempts = 0
        var detached = 0
        SwingUtilities.invokeAndWait {
            val table = JTable()
            val cell = RootCell.RealCommit(LocalFilePath("/a-task", true))
            val native = TableCellRenderer { _, value, _, _, _, _ ->
                assertSame(cell, value)
                table
            }
            val renderer = WorktreeRenderer(properties, colors, RootCellRenderer(properties, colors), native, {
                attempts++
                throw NoSuchMethodError("display")
            }, { detached++ })
            repeat(2) {
                assertSame(table, renderer.getTableCellRendererComponent(table, cell, false, false, 0, 0))
            }
            assertEquals(1, attempts)
            assertEquals(0, detached)
        }
        SwingUtilities.invokeAndWait { assertEquals(1, detached) }
    }

    @Test
    fun `a broken alias source preserves the native paths menu and selected root text`() {
        val paths = WorktreePathsPopup(properties, model, colors) { throw NoSuchMethodError("aliases") }
        val selected = VcsLogFilterObject.fromRoots(listOf(linked))
        val group = paths.createActionGroup() as DefaultActionGroup
        assertTrue(group.childrenCount > 2)
        val roots = group.childActionsOrStubs.filterIsInstance<DefaultActionGroup>().single { it.childrenCount == 3 }
        assertEquals(listOf(linked, other, primary).map { it.name }, roots.childActionsOrStubs.map { it.templateText })
        assertEquals(linked.name, paths.getText(VcsLogFilterObject.collection(selected)))
        assertSame(linked, selected.roots.single())
        assertNull(model.rootFilter)
    }

    @Test
    fun `branch lookup failure keeps all native root toggles with aliases but no partial branch labels`() {
        val group = popup().rootActions { if (it == linked) throw LinkageError("branch") else "main" } as DefaultActionGroup
        val actions = group.childActionsOrStubs.map { it as ToggleAction }
        assertEquals(listOf("primary", "lib", "task"), actions.map { it.templateText })
        assertEquals(listOf(primary, other, linked).map { it.presentableUrl }, actions.map { it.templatePresentation.description })
        assertTrue(actions.none { it.templatePresentation.getClientProperty(ActionUtil.SECONDARY_TEXT) != null })
    }

    @Test
    fun `a reflected cancellation is propagated and the next popup still works`() {
        val cancelled = CancellationException()
        val paths = popup()
        assertSame(cancelled, assertFailsWith<CancellationException> {
            paths.rootActions { throw InvocationTargetException(cancelled) }
        })
        assertEquals(3, (paths.rootActions { null } as DefaultActionGroup).childrenCount)
    }

    @Test
    fun `paths keeps native file actions and puts aliases in worktree order without moving unrelated roots`() {
        val group = popup().createActionGroup() as DefaultActionGroup
        val children = group.childActionsOrStubs
        assertTrue(children.size > 2)
        val roots = children.filterIsInstance<DefaultActionGroup>().single { it.childrenCount == 3 }
        assertEquals(listOf("primary", "lib", "task"), roots.childActionsOrStubs.map { it.templateText })
    }

    @Test
    fun `worktree popup keeps the native toggle actions and shows the checked out branch`() {
        val paths = popup()
        val worktrees = paths.rootActions { if (it == primary) "main" else null } as DefaultActionGroup
        val actions = worktrees.childActionsOrStubs.map { it as ToggleAction }
        assertEquals(listOf("primary", "lib", "task"), actions.map { it.templateText })
        assertEquals("main", actions.first().templatePresentation.getClientProperty(ActionUtil.SECONDARY_TEXT))
        assertTrue(actions.first().synonyms.any { it.get() == "main" })
        assertNull(actions[1].templatePresentation.getClientProperty(ActionUtil.SECONDARY_TEXT))
    }

    @Test
    fun `toolbar names selected worktrees and distinguishes explicit empty from all and reset`() {
        val paths = popup()
        fun text(vararg roots: VirtualFile) = paths.getText(
            VcsLogFilterObject.collection(VcsLogFilterObject.fromRoots(roots.toList())),
        )
        assertEquals("primary +1", text(linked, primary))
        assertEquals("primary", text(primary))
        assertEquals("lib", text(other))
        val none = text()
        assertTrue(none.isNotBlank())
        assertNotEquals(none, text(primary, linked, other))
        assertNotEquals(none, paths.currentText)
        assertEquals(paths.emptyFilterValue, paths.currentText)
    }
}
