package io.github.zhangnima66.gitprism.commit

import com.intellij.openapi.diff.impl.patch.PatchHunk
import com.intellij.openapi.diff.impl.patch.PatchLine
import com.intellij.openapi.diff.impl.patch.TextFilePatch
import kotlin.test.*

class SelectedDiffTest {
    @Test
    fun confirmsOnlyAboveTheLimitAndHonorsTheAnswer() {
        assertTrue(confirmDiffSize(100_000) { fail("10 万字符以内不应弹窗") })
        val confirmations = mutableListOf<Int>()
        assertFalse(confirmDiffSize(100_001) { confirmations.add(it); false })
        assertTrue(confirmDiffSize(250_000) { confirmations.add(it); true })
        assertEquals(listOf(100_001, 250_000), confirmations)
    }

    @Test
    fun promptGuidesNonTrivialChangesToIncludeABriefBody() {
        val diff = "+++ a.kt\n+" + "a".repeat(100_001) + "\n+++ b.kt\n+last line"
        for (protocol in Protocol.entries) {
            val prompt = CommitConfig(protocol = protocol, language = "English").prompt(diff)
            val rules = prompt.substringBefore("\n\n")
            assertContains(rules, "English")
            assertContains(rules, "type(scope): summary")
            assertContains(rules, "For non-trivial changes")
            assertContains(rules, "brief body")
            assertContains(rules, "beyond the summary")
            assertFalse(Regex("mandatory|bullet|single-file", RegexOption.IGNORE_CASE).containsMatchIn(rules))
            assertEquals(diff, prompt.substringAfter("\n\n"))
        }
    }

    @Test
    fun excludesSurroundingSourceFromSelectedPatch() {
        val patch = TextFilePatch(Charsets.UTF_8).apply {
            beforeName = "src/Old.kt"
            afterName = "src/New.kt"
            addHunk(PatchHunk(0, 2, 0, 2).apply {
                addLine(PatchLine(PatchLine.Type.CONTEXT, "unrelated"))
                addLine(PatchLine(PatchLine.Type.REMOVE, "old"))
                addLine(PatchLine(PatchLine.Type.ADD, "new"))
            })
        }
        val diff = buildString { appendPatch(patch) }
        assertContains(diff, "src/Old.kt")
        assertContains(diff, "src/New.kt")
        assertContains(diff, "-old\n+new")
        assertFalse(diff.contains("unrelated"))
    }
}
