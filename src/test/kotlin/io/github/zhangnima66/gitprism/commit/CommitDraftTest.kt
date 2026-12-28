package io.github.zhangnima66.gitprism.commit

import kotlin.test.*

class CommitDraftTest {
    @Test
    fun `no included files means no generation even when other files are displayed`() {
        assertFalse(hasSelection(emptyList<String>(), emptyList<String>()))
        assertTrue(hasSelection(listOf("tracked"), emptyList<String>()))
        assertTrue(hasSelection(emptyList<String>(), listOf("new")))
    }

    @Test
    fun `failed or stopped generation restores draft but never overwrites user edits`() {
        val draft = CommitDraft("original")
        assertEquals("fix: ", draft.append("original", "fix: "))
        assertEquals("fix: 修复", draft.append("fix: ", "修复"))
        assertNull(draft.append("typed", "。"))
        assertNull(draft.restore("typed"))
        assertEquals("original", draft.restore("fix: 修复"))
    }

    @Test
    fun `validate conventional header and preserve multiline body`() {
        val draft = CommitDraft("")
        val text = "feat(vcs)!: 支持新格式\n\nBREAKING CHANGE: 更新协议"
        draft.append("", text)
        assertEquals(text, draft.finish(text))
        assertNull(draft.finish("manually changed"))
        assertFailsWith<CommitError> {
            CommitDraft("").apply { append("", "some explanation") }.finish("some explanation")
        }
    }

    private fun format(raw: String): String? {
        val draft = CommitDraft("原稿")
        val streamed = draft.append("原稿", raw)!!
        return draft.finish(streamed)
    }

    @Test
    fun simpleChangeAllowsOnlyAScopedTitle() {
        assertEquals("fix(ai-commit): 恢复原稿", format(" FIX(AI-Commit)：恢复原稿。 "))
        for (header in listOf("fix: 恢复原稿", "fix(): 恢复原稿", "fix(a,b): 恢复原稿",
            "fix(A.kt): 恢复原稿", "other(ui): 恢复原稿", "fix(ui): 。")) {
            assertFailsWith<CommitError>(header) { format(header) }
        }
    }

    @Test
    fun normalizesListsAndSpacingAfterStreaming() {
        val raw = "```text\r\nFeat(Commit):  支持选择模型。\r\n1. 按厂商筛选模型。\n\n * 按模型显示可用强度.\n```"
        val result = "feat(commit): 支持选择模型\n\n- 按厂商筛选模型\n- 按模型显示可用强度"
        assertEquals(result, format(raw))
        assertEquals(result, format(result))
        assertEquals("fix(ui): 恢复原稿\n\n- 保留手动编辑", format("fix(ui): 恢复原稿\n保留手动编辑。"))
    }

    @Test
    fun stripsHeadingsAndDuplicateDetailsButKeepsVersionNumbers() {
        val title = "fix(sync): 保留已有映射"
        val raw = "$title\n\n变更说明：\n1、保留用户配置\n2.保留用户配置。\n3) 兼容 1.2 版"
        assertEquals("$title\n\n- 保留用户配置\n- 兼容 1.2 版", format(raw))
        assertEquals(title, format("$title\n\n变更说明："))
    }

    @Test
    fun bodyIsOptionalAndPlainDetailsGetBulletsWithoutCappingTheirCount() {
        val title = "feat(vcs): 支持新格式"
        assertEquals(title, format(title))
        assertEquals(title, format("$title\n\n- 支持新格式。"))
        val details = (1..6).map { "说明$it" }
        val raw = title + "\n\n" + details.joinToString("\n")
        assertEquals(title + "\n\n" + details.joinToString("\n") { "- $it" }, format(raw))
    }

    @Test
    fun invalidTitleStillRestoresOnlyTheUntouchedDraft() {
        val draft = CommitDraft("原稿")
        val raw = draft.append("原稿", "fix: 缺少范围")!!
        assertFailsWith<CommitError> { draft.finish(raw) }
        assertEquals("原稿", draft.restore(raw))
        assertNull(draft.restore("手动编辑"))
    }
}
