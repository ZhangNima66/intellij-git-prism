package io.github.zhangnima66.gitprism.deleted

import com.intellij.openapi.actionSystem.Toggleable
import com.intellij.ui.ColorUtil
import java.awt.Color
import kotlin.test.*

class DeletionViewTest {
    private val change = LineCommit("c".repeat(40), 9000, "Chen", "删除")
    private fun block(count: Int) = Deletion(change, 12, List(count) { "\t old($it);" }, emptyList(), emptyList())

    @Test
    fun oneRangeCanCoverTheEntireBlockIncludingTheLastOfOneHundredThousandLines() {
        val large = block(100_000)
        val args = previousArguments(large, "A.java")
        assertTrue("12,+100000" in args)
        assertTrue("--incremental" in args)
        val rows = listOf("${change.hash} 7 12 100000", "author Chen", "author-time 9000", "summary 删除", "filename A.java")
        val authors = parsePrevious(rows, large)
        assertEquals(100_000, authors.size)
        assertSame(authors.first(), large.commitAt(100_000, authors))
    }

    @Test
    fun incrementalBlameCanReturnRangesOutOfOrderAndOmitRepeatedMetadata() {
        val a = "a".repeat(40)
        val b = "b".repeat(40)
        val rows = listOf("$b 13 13 2", "author Huang", "author-time 13", "summary two", "filename A.java",
            "$a 10 12 1", "author Chen", "author-time 12", "summary one", "filename A.java",
            "$a 11 15 1", "filename A.java")
        val authors = parsePrevious(rows, block(4))
        assertEquals(listOf("Chen", "Huang", "Huang", "Chen"), authors.map { it.author })
        assertSame(authors.first(), authors.last())
        assertFailsWith<IllegalArgumentException> { parsePrevious(rows.dropLast(2), block(4)) }
        assertFailsWith<IllegalArgumentException> { parsePrevious(rows, block(3)) }
        assertFailsWith<IllegalArgumentException> { parsePrevious(rows + rows.takeLast(2), block(4)) }
        assertFailsWith<IllegalArgumentException> { parsePrevious(rows.dropLast(1), block(4)) }
    }

    @Test
    fun gutterUsesTheDeletionForTheHeaderAndTheParentForEachBodyRow() {
        val original = change.copy(hash = "a".repeat(40), time = 21)
        val later = change.copy(hash = "b".repeat(40), time = 30)
        val lines = block(2)
        assertEquals(change, lines.commitAt(0, emptyList()))
        assertNull(lines.commitAt(1, emptyList()))
        assertEquals(original, lines.commitAt(1, listOf(original, later)))
        assertEquals(later, lines.commitAt(2, listOf(original, later)))
        assertNull(lines.commitAt(3, listOf(original, later)))
        assertNull(lines.commitAt(-1, listOf(original, later)))
    }

    @Test
    fun includeDeletedLinesIsRecognizedAsACheckableMenuItem() {
        // A selected presentation alone is ignored by IDEA's ActionMenuItem.
        assertIs<Toggleable>(AnnotateIncludingDeletedAction())
    }

    @Test
    fun annotationMenuOnlyOffersExistingActionsAndWaitsForBlameBeforeOfferingCommitActions() {
        fun labels(commit: LineCommit?) = deletionAnnotationActions(commit, {}, {}, {}, {})
            .mapNotNull { it.templatePresentation.text }

        val lines = block(1)
        val original = change.copy(hash = "a".repeat(40))
        val full = listOf("Close Annotations", "Show Diff", "Show in Git Log", "Copy Revision Number", "Deleted Lines History…")
        assertEquals(full, labels(lines.commitAt(0, emptyList())))
        assertEquals(full, labels(lines.commitAt(1, listOf(original))))
        assertEquals(listOf("Close Annotations", "Deleted Lines History…"), labels(lines.commitAt(1, emptyList())))
    }

    @Test
    fun followsTheNativeRankAndUsesCommitTimeForDeletionsMissingFromTheLiveAnnotation() {
        val order = listOf(listOf("latest"), listOf("next", "same"), listOf("old"))
        val times = listOf(8000L, 5000L, 2000L)
        assertEquals(0, colorIndex(change, order, times, 15))
        assertEquals(5, colorIndex(change.copy(hash = "same"), order, times, 15))
        assertEquals(5, colorIndex(change.copy(time = 7000), order, times, 15))
        assertEquals(10, colorIndex(change.copy(time = 1), order, times, 15))
        assertEquals(0, colorIndex(change, emptyList(), emptyList(), 1))
    }

    @Test
    fun keepsHistoryLegibleAgainstTheStrongestAnnotationColorsInEitherTheme() {
        for ((ink, bg) in listOf(0x595E70 to 0xF1AAAA, 0x909297 to 0x793C43,
            0x909297 to 0x305392, 0x595E70 to 0x9FBEFA)) {
            val background = Color(bg)
            assertTrue(ColorUtil.calculateContrastRatio(annotationInk(Color(ink), background), background) >= 4.5)
        }
    }
}
