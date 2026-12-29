package io.github.zhangnima66.gitprism.branch

import com.intellij.openapi.actionSystem.Presentation
import io.github.zhangnima66.gitprism.git.GitRootClassification
import io.github.zhangnima66.gitprism.git.GitRootKind.LINKED
import io.github.zhangnima66.gitprism.git.GitRootKind.PRIMARY
import java.nio.file.Path
import javax.swing.JComponent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WindowBranchActionTest {
    private val main = Path.of("/projects/app")
    private val linked = main.resolve(".claude/worktrees/task")
    private val sibling = Path.of("/external/app")
    private val common = main.resolve(".git")
    private val roots = listOf(
        GitRootClassification(linked, LINKED, common),
        GitRootClassification(sibling, LINKED, common),
        GitRootClassification(main, PRIMARY, common),
    )

    @Test
    fun `toolbar component creation and refresh do not fall through to Java interface defaults`() {
        val action = WindowBranchAction::class.java
        val create = action.getMethod("createCustomComponent", Presentation::class.java, String::class.java)
        val update = action.getMethod("updateCustomComponent", JComponent::class.java, Presentation::class.java)
        assertEquals(action, create.declaringClass)
        assertEquals(action, update.declaringClass)
    }

    @Test
    fun `primary window ignores a linked file or the last repository after closing it`() {
        assertEquals(main, windowWorktree(main, linked, roots))
        assertEquals(main, windowWorktree(main.resolve("module"), sibling, roots.reversed()))
    }

    @Test
    fun `nested linked window wins over containing primary regardless of root order`() {
        for (order in listOf(roots, roots.reversed())) {
            assertEquals(linked, windowWorktree(linked, main, order))
            assertEquals(linked, windowWorktree(linked.resolve("module"), sibling, order))
            assertEquals(sibling, windowWorktree(sibling, linked, order))
        }
    }

    @Test
    fun `use the native widget when already correct or there is no matching root`() {
        assertNull(windowWorktree(main, main, roots))
        assertNull(windowWorktree(linked, linked, roots))
        assertNull(windowWorktree(Path.of("/projects/application"), linked, roots))
        assertNull(windowWorktree(main.parent, main, roots))
        assertNull(windowWorktree(main, linked, roots.drop(1)))
    }

    @Test
    fun `unrelated projects and submodules keep their own operations`() {
        val other = main.resolve("library")
        val module = main.resolve("sub")
        val all = roots + listOf(
            GitRootClassification(other, PRIMARY, other.resolve(".git")),
            GitRootClassification(module, PRIMARY, common.resolve("modules/sub")),
        )
        assertNull(windowWorktree(main, other, all))
        assertNull(windowWorktree(other, linked, all))
        assertNull(windowWorktree(main, module, all))
        assertNull(windowWorktree(module, linked, all))
    }

    @Test
    fun `incomplete or ambiguous metadata never redirects an operation to the parent`() {
        val nested = linked.resolve("nested")
        for (root in listOf(
            GitRootClassification(nested, null, common),
            GitRootClassification(nested, LINKED, null),
            GitRootClassification(nested, PRIMARY, common),
        )) {
            assertNull(windowWorktree(nested, main, roots + root))
            assertNull(windowWorktree(main, nested, roots + root))
        }
    }
}
