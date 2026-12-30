package io.github.zhangnima66.gitprism.review

import git4idea.commands.GitCommand
import git4idea.commands.GitCommandResult
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CancellationException
import kotlin.test.*

class MergeBaseTest {
    @get:Rule val tmp = TemporaryFolder()
    private val main = "refs/heads/main"
    private val topic = "refs/heads/feature_x"
    private val review = Review(main, topic)
    private val git = MergeBase { command, args -> run(command.name(), *args.toTypedArray()) }

    private fun run(vararg args: String): GitCommandResult {
        val proc = ProcessBuilder(listOf("git", "-c", "user.name=Test", "-c", "user.email=test@example.org",
            "-c", "commit.gpgSign=false", "-c", "core.hooksPath=/dev/null") + args).directory(tmp.root).start()
        proc.outputStream.close()
        val output = proc.inputStream.bufferedReader().readLines()
        val errors = proc.errorStream.bufferedReader().readLines()
        return GitCommandResult(false, proc.waitFor(), errors, output)
    }

    private fun cmd(vararg args: String): String {
        val result = run(*args)
        assertTrue(result.success(), result.errorOutput.toString())
        return result.output.joinToString("\n")
    }

    // Build arbitrary topologies without ever checking out a branch.
    private fun commit(text: String, vararg parents: String): String {
        tmp.root.resolve("file").writeText(text)
        cmd("add", "file")
        return cmd("commit-tree", cmd("write-tree"), "-m", text, *parents.flatMap { listOf("-p", it) }.toTypedArray())
    }

    private fun tips(base: String, target: String) {
        cmd("update-ref", main, base)
        cmd("update-ref", topic, target)
    }

    @BeforeTest fun init() { cmd("init", "-b", "main") }

    @Test fun forkUsesTheChosenSideAndPinsBothTipsBeforeMergeBase() {
        val c = commit("C")
        val f = commit("F", c)
        val i = commit("I", c)
        tips(f, i)
        cmd("tag", "feature_x", f)
        cmd("update-ref", "refs/remotes/origin/main", f)
        assertEquals(ReviewSnapshot(i, f, listOf(c)), git.resolve(Review(topic, main)))
        val moving = MergeBase { command, args ->
            if (command == GitCommand.MERGE_BASE) {
                assertEquals(listOf("--all", f, i), args)
                tips(i, f)
            }
            run(command.name(), *args.toTypedArray())
        }
        assertEquals(ReviewSnapshot(f, i, listOf(c)), moving.resolve(Review("refs/remotes/origin/main", topic)))
        assertTrue(git.hasChanges(c, i))
    }

    @Test fun latestMergedBaseWinsAndResolutionAndUnrelatedFeatureRemain() {
        val c = commit("C")
        val d = commit("D", c)
        val e = commit("E", d)
        val h = commit("H", commit("G", c), d)
        val m = commit("resolved", h, e)
        val i = commit("with other feature", m, commit("other", c))
        val f = commit("F", e)
        tips(f, i)
        assertEquals(ReviewSnapshot(f, i, listOf(e)), git.resolve(review))
        assertTrue(git.hasChanges(e, i))
        assertTrue(git.hasChanges(e, m))
    }

    @Test fun ancestorsSameTipAndIdenticalTrees() {
        val c = commit("C")
        val f = commit("F", c)
        tips(c, f)
        assertEquals(ReviewSnapshot(c, f, listOf(c)), git.resolve(review))
        tips(f, c)
        assertEquals(ReviewSnapshot(f, c, listOf(c)), git.resolve(review))
        tips(f, f)
        assertEquals(ReviewSnapshot(f, f, listOf(f)), git.resolve(review))
        val reverted = commit("C", f)
        tips(c, reverted)
        assertFalse(git.hasChanges(c, reverted))
    }

    @Test fun rebasedTopicStartsAtNewBaseAndIgnoresIndexAndWorkingTree() {
        val c = commit("C")
        val f = commit("F", c)
        val i = commit("I", f)
        tips(f, i)
        tmp.root.resolve("file").writeText("unstaged")
        tmp.root.resolve("extra").writeText("staged")
        cmd("add", "extra")
        val status = cmd("status", "--porcelain")
        assertEquals(ReviewSnapshot(f, i, listOf(f)), git.resolve(review))
        assertTrue(git.hasChanges(f, i))
        assertEquals(status, cmd("status", "--porcelain"))
    }

    @Test fun crissCrossReturnsAllBestBases() {
        val c = commit("C")
        val a = commit("left", c)
        val b = commit("right", c)
        tips(commit("first", a, b), commit("second", b, a))
        assertEquals(setOf(a, b), git.resolve(review).starts.toSet())
    }

    @Test fun missingRefUnrelatedAndShallowHistoriesAreDistinct() {
        val a = commit("A")
        val b = commit("B")
        tips(a, b)
        assertContains(assertFailsWith<ReviewFailure> { git.resolve(review) }.message!!, "没有共同")
        tmp.root.resolve(".git/shallow").writeText("$b\n")
        assertContains(assertFailsWith<ReviewFailure> { git.resolve(review) }.message!!, "浅克隆")
        cmd("update-ref", "-d", topic)
        cmd("tag", "feature_x", a)
        assertContains(assertFailsWith<ReviewFailure> { git.resolve(review) }.message!!, topic)
    }

    @Test fun failuresAndCancellationNeverBecomeAnArbitraryComparison() {
        val a = commit("A")
        tips(a, commit("B", a))
        for (code in listOf(0, 128)) {
            val broken = MergeBase { command, args ->
                if (command == GitCommand.MERGE_BASE) GitCommandResult(false, code, listOf("failure"), listOf("bad"))
                else run(command.name(), *args.toTypedArray())
            }
            assertFailsWith<ReviewFailure> { broken.resolve(review) }
        }
        assertFailsWith<CancellationException> { MergeBase { _, _ -> throw CancellationException() }.resolve(review) }
    }
}
