package io.github.zhangnima66.gitprism.branch

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MergedBranchesTest {
    private fun MergeTarget.base(vararg refs: String) = resolve(
        hasRemote = { "refs/remotes/$it" in refs },
        hasLocal = { "refs/heads/$it" in refs },
    )

    @Test
    fun remoteWinsAndThereIsNoImplicitMainOrHeadFallback() {
        val target = MergeTarget()
        val remote = "refs/remotes/origin/master"
        val local = "refs/heads/master"
        assertEquals(remote, target.base(remote, local))
        assertEquals(remote, target.base(remote))
        assertEquals(local, target.base(local, "refs/remotes/origin/main"))
        assertNull(target.base("refs/heads/main", "refs/remotes/origin/main", "refs/remotes/origin/HEAD"))
    }

    @Test
    fun onlyTheConfiguredBranchAndOriginAreCandidates() {
        for (name in listOf("master", "main", "develop", "release/发布")) {
            val remote = "refs/remotes/origin/$name"
            val local = "refs/heads/$name"
            val target = MergeTarget(name)
            assertEquals(remote, target.base(local, remote))
            assertEquals(local, target.base(local, "refs/remotes/upstream/$name"))
            assertNull(target.base("refs/tags/$name", "refs/heads/other", "refs/heads/origin/$name"))
            val localOnly = target.copy(preferRemote = false)
            assertEquals(local, localOnly.base(remote, local))
            assertNull(localOnly.base(remote))
        }
        assertNull(MergeTarget("main").base("refs/remotes/origin/master", "refs/heads/master"))
    }

    @Test
    fun onlyShortBranchNamesAreAccepted() {
        for (branch in listOf("", " ", "-f", "HEAD", "@", "refs/heads/main", "origin/main", "a b",
            "x..y", "x@{1}", "x~", "x^", "x:y", "x?", "x*", "x[", "x\\y", "x\ny",
            "x.lock", "x.lock/y", ".x", "x/.y", "x.", "/x", "x/", "x//y")) {
            assertFalse(MergeTarget(branch).isValid(), branch)
        }
        for (branch in listOf("master", "main", "develop", "group/release-1.2", "发布/候选")) {
            assertTrue(MergeTarget(branch).isValid(), branch)
        }
    }

    @Test
    fun excludesOnlyTheSelectedBaseAndPreservesWholeLocalNames() {
        val refs = listOf("refs/heads/master", "refs/heads/fix/发布", "refs/heads/main",
            "refs/remotes/origin/main", "refs/tags/v1", "refs/heads/team/master", "refs/heads/", "")
        assertEquals(setOf("main", "fix/发布", "team/master"), mergedLocalNames(refs, "master"))
        val merged = MergedBranches("origin/main", mergedLocalNames(refs, "main"))
        assertEquals(setOf("master", "fix/发布", "team/master"), merged.names)
        val data = mapOf("repo" to merged)
        assertEquals("已合并到 origin/main", mergeHint(data, listOf("repo"), "master"))
        assertNull(mergeHint(data, listOf("repo"), "main"))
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
