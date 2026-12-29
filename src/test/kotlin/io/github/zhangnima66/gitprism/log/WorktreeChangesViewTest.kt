package io.github.zhangnima66.gitprism.log

import com.intellij.dvcs.repo.Repository
import com.intellij.dvcs.ui.RepositoryChangesBrowserNode
import com.intellij.openapi.vcs.FilePath
import com.intellij.openapi.vcs.changes.ui.ChangesBrowserNode
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightVirtualFile
import com.intellij.ui.ColorUtil
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.SimpleTextAttributes
import com.intellij.vcs.log.ui.VcsLogColorManager
import java.awt.Color
import java.lang.reflect.Proxy
import javax.swing.tree.DefaultTreeModel
import javax.swing.tree.MutableTreeNode
import kotlin.test.*

class WorktreeChangesViewTest {
    private val primary = LightVirtualFile("app")
    private val linked = LightVirtualFile("a714")
    private val other = LightVirtualFile("primary")
    private val styles = linkedMapOf<VirtualFile, WorktreeStyle>(
        primary to WorktreeStyle("primary", 1), linked to WorktreeStyle("a714", 3),
    )

    private fun node(root: VirtualFile): RepositoryChangesBrowserNode {
        val repo = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Repository::class.java)) { _, method, _ ->
            when (method.name) {
                "getRoot" -> root
                "toString" -> root.name
                else -> error("Unexpected repository call " + method.name)
            }
        } as Repository
        val native = object : VcsLogColorManager {
            override fun getPathColor(path: FilePath, colorId: String) = Color.GRAY
            override fun getPaths() = emptyList<FilePath>()
        }
        return RepositoryChangesBrowserNode(repo, native).apply { markAsHelperNode() }
    }

    @Test
    fun onlyReordersParticipatingSiblingsAfterNativeSortAndKeepsTheirChildren() {
        val root = ChangesBrowserNode.createRoot()
        val model = DefaultTreeModel(root)
        val group = ChangesBrowserNode.createRoot()
        root.add(group)
        val first = node(linked)
        val unrelated = node(other)
        val main = node(primary)
        val child = ChangesBrowserNode.createRoot()
        val second = ChangesBrowserNode.createRoot()
        main.add(child)
        main.add(second)
        group.add(first)
        group.add(unrelated)
        group.add(main)
        val another = ChangesBrowserNode.createRoot()
        root.add(another)
        val lone = node(linked)
        another.add(lone)

        styleChangesWhenBuilt(model, styles)
        model.nodeStructureChanged(group)
        assertSame(first, group.getChildAt(0))
        model.nodeStructureChanged(root)
        assertTrue(model.treeModelListeners.isEmpty())
        val newMain = group.getChildAt(0) as RepositoryChangesBrowserNode
        assertSame(main.userObject, newMain.userObject)
        assertFalse(newMain.isMeaningfulNode)
        assertSame(child, newMain.getChildAt(0))
        assertSame(second, newMain.getChildAt(1))
        assertSame(newMain, child.parent)
        assertSame(unrelated, group.getChildAt(1))
        assertSame(first.userObject, (group.getChildAt(2) as RepositoryChangesBrowserNode).userObject)
        assertEquals(1, another.childCount)
        assertSame(lone.userObject, (another.getChildAt(0) as RepositoryChangesBrowserNode).userObject)
        model.nodeStructureChanged(root)
        assertSame(newMain, group.getChildAt(0))
    }

    @Test
    fun failedInsertionRestoresEveryOriginalRowAndItsChildren() {
        var reject = false
        val root = object : ChangesBrowserNode<String>("root") {
            override fun insert(child: MutableTreeNode, index: Int) {
                super.insert(child, index)
                if (reject && index == 1) {
                    reject = false
                    throw NoSuchMethodError("insert")
                }
            }
        }
        val model = DefaultTreeModel(root)
        val first = node(linked)
        val second = node(primary)
        val file = ChangesBrowserNode.createRoot()
        val otherFile = ChangesBrowserNode.createRoot()
        first.add(file)
        second.add(otherFile)
        root.add(first)
        root.add(second)
        reject = true
        styleChangesWhenBuilt(model, styles)
        model.nodeStructureChanged(root)
        assertEquals(2, root.childCount)
        assertSame(first, root.getChildAt(0))
        assertSame(second, root.getChildAt(1))
        assertSame(first, file.parent)
        assertSame(second, otherFile.parent)
    }

    @Test
    fun incompatibleStylesLeaveEveryNativeNodeAndChildInPlace() {
        val root = ChangesBrowserNode.createRoot()
        val model = DefaultTreeModel(root)
        val first = node(linked)
        val second = node(primary)
        val child = ChangesBrowserNode.createRoot()
        second.add(child)
        root.add(first)
        root.add(second)
        val broken = object : Map<VirtualFile, WorktreeStyle> by styles {
            override fun get(key: VirtualFile): WorktreeStyle? {
                if (key == linked) throw NoSuchMethodError("style")
                return styles[key]
            }
        }
        styleChangesWhenBuilt(model, broken)
        model.nodeStructureChanged(root)
        assertSame(first, root.getChildAt(0))
        assertSame(second, root.getChildAt(1))
        assertSame(second, child.parent)
        assertTrue(model.treeModelListeners.isEmpty())
    }

    @Test
    fun noStylesOrNoRepositoryGroupingLeavesTheModelAlone() {
        val root = ChangesBrowserNode.createRoot()
        val model = DefaultTreeModel(root)
        val file = ChangesBrowserNode.createRoot()
        root.add(file)
        styleChangesWhenBuilt(model, emptyMap())
        assertTrue(model.treeModelListeners.isEmpty())
        styleChangesWhenBuilt(model, styles)
        model.nodeStructureChanged(root)
        assertSame(file, root.getChildAt(0))
    }

    @Test
    fun branchLabelIsSecondaryAndRetainsTheNativeTextAndTooltip() {
        for ((text, background) in listOf(
            Color.BLACK to Color.WHITE,
            Color.BLACK to Color(0xD4E2FF),
            Color(0xDFE1E5) to Color(0x1E1F22),
            Color(0xCFD2D7) to Color(0x2A436E),
        )) {
            val row = SimpleColoredComponent()
            val count = SimpleTextAttributes.GRAYED_ATTRIBUTES
            row.append("primary ", SimpleTextAttributes.REGULAR_ATTRIBUTES)
            row.append("9 files", count)
            row.append(" ")
            row.append(" refactor/分支 ", SimpleTextAttributes(Color.GRAY, text, null, SimpleTextAttributes.STYLE_OPAQUE))
            row.toolTipText = "refactor/分支"

            styleBranchLabel(row, text, background)

            assertEquals("primary 9 files  refactor/分支 ", row.getCharSequence(false).toString())
            assertEquals("refactor/分支", row.toolTipText)
            val files = row.iterator(1)
            assertEquals("9 files", files.next())
            assertSame(count, files.textAttributes)
            val label = row.iterator(3)
            assertEquals(" refactor/分支 ", label.next())
            assertNull(label.tag)
            assertNull(label.textAttributes.bgColor, "the rectangular fill must be removed")
            val muted = assertNotNull(label.textAttributes.fgColor)
            val contrast = ColorUtil.calculateContrastRatio(muted, background)
            assertTrue(contrast >= 4.5, "branch should be readable on $background")
            assertTrue(contrast < ColorUtil.calculateContrastRatio(text, background))
        }
    }

    @Test
    fun rowsWithoutBranchKeepTheirCountStyle() {
        val row = SimpleColoredComponent()
        val count = SimpleTextAttributes.GRAYED_ATTRIBUTES
        row.append("primary ", SimpleTextAttributes.REGULAR_ATTRIBUTES)
        row.append("9 files", count)
        styleBranchLabel(row, Color.BLACK, Color.WHITE)
        val files = row.iterator(1)
        assertEquals("9 files", files.next())
        assertSame(count, files.textAttributes)
        assertEquals(2, row.fragmentCount)
    }
}
