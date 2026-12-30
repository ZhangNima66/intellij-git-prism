package io.github.zhangnima66.gitprism.review

import com.intellij.openapi.util.Disposer
import com.intellij.vcs.git.actions.GitSingleRefActions
import git4idea.actions.branch.GitBranchActionsDataKeys
import kotlin.test.*

class ReviewActionsTest {
    private val main = "refs/heads/main"
    private val topic = "refs/heads/feature_x"
    private val remote = "refs/remotes/origin/main"

    @Test fun shortcutUsesTheExactKeysPopulatedByGit4Idea() {
        assertSame(GitSingleRefActions.SELECTED_REF_DATA_KEY, selectedRef)
        assertSame(GitBranchActionsDataKeys.AFFECTED_REPOSITORIES, affectedRepositories)
    }

    @Test fun logOffersBothTargetsAndShortcutOnlyReviewsCurrent() {
        val options = setOf(Review(main, topic), Review(topic, main))
        assertEquals(options, reviewDirections(main, topic).toSet())
        assertEquals(options, reviewDirections(topic, main).toSet())
        assertEquals(Review(remote, topic), currentReview(remote, listOf(topic)))
        assertEquals(Review(remote, main), currentReview(remote, listOf(main, main)))
        assertNull(currentReview(main, listOf(main)))
        assertNull(currentReview(main, listOf(null)))
        assertNull(currentReview(main, listOf(remote)))
        assertNull(currentReview(main, listOf(topic, null)))
        assertNull(currentReview(remote, listOf(topic, main)))
        assertNull(currentReview(remote, emptyList()))
        assertTrue(reviewDirections(main, main).isEmpty())
        assertTrue(reviewDirections(main, "refs/tags/v1").isEmpty())
        assertEquals("feature_x", Review(main, topic).targetLabel)
        assertEquals(remote, Review("refs/heads/origin/main", remote).targetLabel)
    }

    @Test fun closingATabOrUnloadingRestoresEachMenuExactlyOnce() {
        val menus = ReviewMenus()
        val first = Disposer.newDisposable()
        val second = Disposer.newDisposable()
        val restored = mutableListOf<String>()
        menus.onClose(first) { restored.add("first") }
        menus.onClose(second) { restored.add("second") }
        Disposer.dispose(first)
        assertEquals(listOf("first"), restored)
        Disposer.dispose(menus)
        Disposer.dispose(second)
        assertEquals(listOf("first", "second"), restored)
    }

    @Test fun onlySharedRepositoriesAreEligibleAndLinkedRootsCountOnce() {
        val groups = listOf(listOf("primary", "linked"), listOf("other"))
        assertEquals(listOf("linked"), reviewRoots(groups, listOf("primary"), listOf("linked")))
        assertEquals(listOf("primary", "other"), reviewRoots(groups, groups.flatten(), groups.flatten()))
        assertEquals(listOf("linked"), reviewRoots(groups, listOf("linked"), groups.flatten()))
        assertTrue(reviewRoots(groups, listOf("primary"), listOf("other")).isEmpty())
    }
}
