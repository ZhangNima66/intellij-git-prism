package io.github.zhangnima66.gitprism.branch

import com.intellij.ui.SimpleColoredComponent
import git4idea.GitLocalBranch
import git4idea.GitStandardRemoteBranch
import git4idea.repo.GitRemote
import java.util.concurrent.CancellationException
import javax.swing.JComponent
import javax.swing.JTree
import javax.swing.SwingUtilities
import javax.swing.tree.TreeCellRenderer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MergeRendererTest {
    @Test
    fun aFailedDecorationImmediatelyRestoresTheReusedNativeCellEvenOnCancellation() {
        SwingUtilities.invokeAndWait {
            for (failure in listOf(NoSuchMethodError("tooltip"), CancellationException())) {
                val tree = JTree()
                val label = SimpleColoredComponent()
                val border = label.border
                label.toolTipText = "native"
                label.addPropertyChangeListener(JComponent.TOOL_TIP_TEXT_KEY) {
                    if (it.newValue != "native") throw failure
                }
                val native = TreeCellRenderer { _, _, _, _, _, _, _ -> label }
                val renderer = MergeRenderer(native, listOf("repo"), mapOf("repo" to MergedBranches("master", setOf("done"))))
                fun render() = renderer.getTreeCellRendererComponent(tree, GitLocalBranch("done"), false, false, true, 0, false)
                if (failure is CancellationException) {
                    assertSame(failure, assertFailsWith<CancellationException> { render() })
                } else {
                    assertSame(label, render())
                }
                assertSame(border, label.border)
                assertEquals("native", label.toolTipText)
            }
        }
    }

    @Test
    fun customBaseIsLiteralTextEvenInANativeHtmlTooltip() {
        SwingUtilities.invokeAndWait {
            val label = SimpleColoredComponent().apply { toolTipText = "<html>master</html>" }
            val native = TreeCellRenderer { _, _, _, _, _, _, _ -> label }
            val renderer = MergeRenderer(native, listOf("repo"),
                mapOf("repo" to MergedBranches("origin/team/a&b<1>", setOf("master"))))
            renderer.getTreeCellRendererComponent(JTree(), GitLocalBranch("master"), false, false, true, 0, false)
            assertEquals("<html>master<br>已合并到 origin/team/a&amp;b&lt;1&gt;</html>", label.toolTipText)
            renderer.detach()
            assertEquals("<html>master</html>", label.toolTipText)
        }
    }

    @Test
    fun aReusedCellKeepsItsNativeTooltipAndDoesNotLeakTheMarkerToOtherRows() {
        SwingUtilities.invokeAndWait {
            val tree = JTree()
            val label = SimpleColoredComponent()
            val border = label.border
            val right = label.insets.right
            label.toolTipText = "done → origin/done"
            val native = TreeCellRenderer { _, _, _, _, _, _, _ -> label }
            val renderer = MergeRenderer(native, listOf("repo"),
                mapOf("repo" to MergedBranches("origin/master", setOf("done", "origin/done"))))
            fun render(value: Any) = renderer.getTreeCellRendererComponent(tree, value, false, false, true, 0, false)
            val remote = GitRemote("origin", emptyList(), emptyList(), emptyList(), emptyList())
            val done = GitLocalBranch("done")
            val tip = "done → origin/done · 已合并到 origin/master"
            assertSame(label, render(done))
            assertEquals(tip, label.toolTipText)
            val markedRight = label.insets.right
            assertTrue(markedRight > right)
            for (other in listOf(GitLocalBranch("next"), GitLocalBranch("master"),
                GitStandardRemoteBranch(remote, "done"), "Local Branches")) {
                render(done)
                assertEquals(markedRight, label.insets.right)
                assertEquals(tip, label.toolTipText)
                render(other)
                assertSame(border, label.border)
                assertEquals("done → origin/done", label.toolTipText)
            }
            render(done)
            assertSame(native, renderer.detach())
            assertSame(border, label.border)
            assertEquals("done → origin/done", label.toolTipText)
        }
    }
}
