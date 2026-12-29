package io.github.zhangnima66.gitprism.log

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.progress.ProcessCanceledException
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.CancellationException
import javax.swing.table.DefaultTableCellRenderer
import javax.swing.table.TableColumn
import kotlin.test.*

class LogCompatibilityTest {
    @Test
    fun `missing renderer and popup classes do not prevent unrelated features from loading`() {
        val pluginPackage = "io.github.zhangnima66.gitprism."
        val removed = setOf(
            "com.intellij.vcs.log.ui.table.RootCellRenderer",
            "com.intellij.vcs.log.ui.filter.VcsLogPopupComponentAction",
            "com.intellij.vcs.git.branch.tree.GitBranchesTreeSingleRepoModel",
            "com.intellij.ui.popup.PopupDispatcher",
        )
        val loader = object : ClassLoader(javaClass.classLoader) {
            override fun loadClass(name: String, resolve: Boolean): Class<*> {
                if (name in removed) throw ClassNotFoundException(name)
                if (!name.startsWith(pluginPackage)) return super.loadClass(name, resolve)
                findLoadedClass(name)?.let { return it }
                val bytes = parent.getResourceAsStream(name.replace('.', '/') + ".class")?.use { it.readBytes() }
                    ?: throw ClassNotFoundException(name)
                return defineClass(name, bytes, 0, bytes.size).also { if (resolve) resolveClass(it) }
            }
        }
        for (name in listOf("log.WorktreeLogUiProvider", "log.WorktreeLogColumn", "log.WorktreePathsPopup",
            "log.OpenWorktreeAction", "branch.MergeRenderer")) {
            val type = Class.forName(pluginPackage + name, true, loader)
            assertSame(loader, type.classLoader)
            assertTrue(type.declaredMethods.isNotEmpty())
        }
        assertFailsWith<NoClassDefFoundError> { Class.forName(pluginPackage + "log.WorktreeRenderer", true, loader) }
    }

    @Test
    fun `each failing enhancement reports once without disabling another tab or swallowing cancellation`() {
        val warnings = mutableListOf<Throwable>()
        val feature = UiFeature("test") { _, cause -> warnings.add(cause) }
        for (cancelled in listOf(ProcessCanceledException(), CancellationException())) {
            assertSame(cancelled, assertFailsWith<CancellationException> { feature.attempt { throw cancelled } })
            assertSame(cancelled, assertFailsWith<CancellationException> {
                feature.attempt { throw InvocationTargetException(InvocationTargetException(cancelled)) }
            })
        }
        assertTrue(warnings.isEmpty())
        val cancelled = ProcessCanceledException()
        assertSame(cancelled, assertFailsWith<ProcessCanceledException> {
            feature.attempt {
                withRollback({ error("rollback failed") }) { throw cancelled }
            }
        })
        assertTrue(warnings.isEmpty())
        val missing = NoClassDefFoundError("old layout")
        assertNull(feature.attempt { throw missing })
        assertNull(feature.attempt { throw IllegalAccessException() })
        assertSame(missing, warnings.single())
        assertEquals("native", feature.attempt { "native" })
        assertFailsWith<AssertionError> { feature.attempt { throw AssertionError() } }
        assertFailsWith<OutOfMemoryError> { feature.attempt { throw InvocationTargetException(OutOfMemoryError()) } }
    }

    @Test
    fun `a partially replaced Paths action is rolled back without touching unrelated actions`() {
        val original = DefaultActionGroup()
        val replacement = DefaultActionGroup()
        val other = DefaultActionGroup()
        val group = object : DefaultActionGroup(listOf(other, original)) {
            override fun replaceAction(oldAction: AnAction, newAction: AnAction): Boolean {
                val changed = super.replaceAction(oldAction, newAction)
                if (newAction === replacement) throw NoSuchMethodError("layout changed")
                return changed
            }
        }
        val toolbar = DefaultActionGroup(listOf(group))
        assertFailsWith<NoSuchMethodError> {
            installFilterActions(toolbar, group, original, replacement, DefaultActionGroup())
        }
        assertContentEquals(listOf<AnAction>(other, original), group.childActionsOrStubs.toList())
        assertSame(group, toolbar.childActionsOrStubs.single())
    }

    @Test
    fun `failed measurements roll back the native renderer and widths even on later updates`() {
        val native = DefaultTableCellRenderer()
        val enhanced = DefaultTableCellRenderer()
        val column = TableColumn(0, 80, native, null).apply {
            minWidth = 60
            maxWidth = 100
        }
        var fail = false
        val display = RootColumnDisplay(column, enhanced) {
            column.maxWidth = 160
            column.minWidth = 160
            column.preferredWidth = 160
            if (fail) throw NoSuchMethodError("rootColumnUpdated")
        }
        display.show(true)
        assertSame(enhanced, column.cellRenderer)
        fail = true
        assertFailsWith<NoSuchMethodError> { display.show(true) }
        assertSame(native, column.cellRenderer)
        assertEquals(listOf(60, 100, 80, 80), listOf(column.minWidth, column.maxWidth, column.preferredWidth, column.width))
        column.width = 90
        display.restore()
        assertEquals(90, column.width)
        val replacement = DefaultTableCellRenderer()
        column.cellRenderer = replacement
        display.show(true)
        display.restore()
        assertSame(replacement, column.cellRenderer)
    }
}
