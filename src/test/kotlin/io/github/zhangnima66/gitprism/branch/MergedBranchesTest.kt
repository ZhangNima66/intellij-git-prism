package io.github.zhangnima66.gitprism.branch

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MergedBranchesTest {
    @Test
    fun remoteWinsAndThereIsNoImplicitMainOrHeadFallback() {
        assertEquals("refs/remotes/origin/master", mergeBase(true, true))
        assertEquals("refs/remotes/origin/master", mergeBase(true, false))
        assertEquals("refs/heads/master", mergeBase(false, true))
        assertNull(mergeBase(false, false))
    }

    @Test
    fun preservesWholeNamesAndSkipsRemoteBranchesTagsAndMaster() {
        val merged = mergedLocalNames(listOf("refs/heads/master", "refs/heads/fix/发布",
            "refs/remotes/origin/main", "refs/tags/v1", "refs/heads/team/master", "refs/heads/", ""))
        assertEquals(setOf("fix/发布", "team/master"), merged)
    }

    @Test
    fun everyRepositoryInTheRowMustAgreeAndWorktreesShareOneResult() {
        val first = MergedBranches("origin/master", setOf("shared", "one"))
        val second = MergedBranches("master", setOf("shared"))
        val data = mapOf("repo" to first, "linked" to first, "another" to second)
        assertEquals("已合并到 origin/master", mergeHint(data, listOf("repo", "linked"), "one"))
        assertEquals("已合并到 origin/master、master", mergeHint(data, listOf("repo", "another"), "shared"))
        assertNull(mergeHint(data, listOf("repo", "another"), "one"))
        assertNull(mergeHint(data, listOf("repo", "unknown"), "one"))
        assertNull(mergeHint(data, emptyList(), "one"))
        assertNull(mergeHint(data, listOf("repo"), "master"))
    }
}
