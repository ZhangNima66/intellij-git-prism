package io.github.zhangnima66.gitprism.log

import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.vcs.FilePath
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightVirtualFile
import com.intellij.vcs.log.impl.MainVcsLogUiProperties
import com.intellij.vcs.log.ui.VcsLogColorManager
import com.intellij.vcs.log.ui.filter.FileFilterModel
import com.intellij.vcs.log.visible.filters.VcsLogFilterObject
import java.awt.Color
import java.lang.reflect.Proxy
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
