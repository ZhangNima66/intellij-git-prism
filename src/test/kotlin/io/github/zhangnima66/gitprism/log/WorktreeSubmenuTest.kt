package io.github.zhangnima66.gitprism.log

import git4idea.branch.GitBranchType
import java.awt.Rectangle
import javax.swing.JTree
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WorktreeSubmenuTest {
    private val screen = Rectangle(100, 30, 1200, 800)

    @Test
    fun `a failed popup resize leaves the native border and allows a later installation`() {
        SwingUtilities.invokeAndWait {
            val tree = JTree()
            val native = tree.border
            assertFailsWith<LinkageError> { styleSubmenu(tree) { throw LinkageError("setSize") } }
            assertSame(native, tree.border)
            assertNull(tree.getClientProperty("gitprism.submenu.installed"))
            styleSubmenu(tree) {}
            assertEquals(true, tree.getClientProperty("gitprism.submenu.installed"))
        }
    }

    @Test
    fun `match the parent height and preserve the original width and anchor when possible`() {
        val child = Rectangle(450, 120, 375, 330)
        assertEquals(Rectangle(450, 120, 375, 650), submenuBounds(child, 650, screen))
        assertEquals(330, child.height)
    }

    @Test
    fun `move the submenu up at the bottom edge and respect the usable screen height`() {
        val child = Rectangle(450, 500, 375, 330)
        assertEquals(Rectangle(450, 180, 375, 650), submenuBounds(child, 650, screen))
        assertEquals(Rectangle(450, 30, 375, 800), submenuBounds(child, 980, screen))
    }

    @Test
    fun `open recent and local by default and restore explicit choices independently`() {
        val saved = mutableMapOf<GitBranchType, Boolean>()
        fun expanded(group: GitBranchType) = groupExpanded(group, saved[group])
        assertTrue(expanded(GitBranchType.RECENT))
        assertTrue(expanded(GitBranchType.LOCAL))
        assertFalse(expanded(GitBranchType.REMOTE))
        saved[GitBranchType.LOCAL] = false
        saved[GitBranchType.REMOTE] = true
        assertTrue(expanded(GitBranchType.RECENT))
        assertFalse(expanded(GitBranchType.LOCAL))
        assertTrue(expanded(GitBranchType.REMOTE))
    }
}
