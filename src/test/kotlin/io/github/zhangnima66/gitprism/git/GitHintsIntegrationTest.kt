package io.github.zhangnima66.gitprism.git

import org.junit.Rule
import org.junit.rules.TemporaryFolder
import io.github.zhangnima66.gitprism.blame.blameArguments
import io.github.zhangnima66.gitprism.blame.parseBlame
import io.github.zhangnima66.gitprism.branch.MergeTarget
import io.github.zhangnima66.gitprism.branch.groupWorktreesByCommonDir
import io.github.zhangnima66.gitprism.branch.mergedArguments
import io.github.zhangnima66.gitprism.branch.mergedLocalNames
import io.github.zhangnima66.gitprism.deleted.*
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GitHintsIntegrationTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun git(vararg args: String, input: String = ""): List<String> {
        val process = ProcessBuilder(listOf("git", "-c", "user.name=Lens Test", "-c", "user.email=test@example.org",
            "-c", "commit.gpgSign=false", "-c", "core.hooksPath=/dev/null") + args)
            .directory(tmp.root).redirectErrorStream(true).start()
        process.outputStream.bufferedWriter().use { it.write(input) }
        val result = process.inputStream.bufferedReader().readLines()
        assertEquals(0, process.waitFor(), result.joinToString("\n"))
        return result
    }

    private val file = "中文 测试.txt"
    private fun init() {
        git("init", "-b", "master")
        tmp.root.resolve(file).writeText("first\nsecond\n")
        git("add", "--", file)
        git("commit", "-m", "初始内容")
    }

    @Test
    fun symbolicAliasesOfSharedMetadataUseOneMergeQuery() {
        val common = tmp.newFolder("common").toPath()
        val alias = Files.createSymbolicLink(tmp.root.toPath().resolve("alias"), common)
        val other = tmp.newFolder("other").toPath()
        val groups = groupWorktreesByCommonDir(mapOf("primary" to alias, "linked" to common, "other" to other))
        assertEquals(listOf(listOf("primary", "linked"), listOf("other")), groups.toList())
    }

    @Test
    fun unsavedInsertionPreservesAnnotationsForShiftedLines() {
        init()
        fun read(line: Int) = parseBlame(git("blame", *blameArguments(line, file).toTypedArray(),
            input = "new\nfirst\nsecond\n"))!!
        assertEquals("You • Uncommitted changes", read(0).text())
        assertTrue(read(2).text().endsWith(" • 初始内容"))
        assertEquals("first\nsecond\n", tmp.root.resolve(file).readText())
    }

    @Test
    fun deletedLinesPointToTheDeletionAndEachPreviousAuthorRevision() {
        init()
        fun commit(content: String, message: String): String {
            tmp.root.resolve(file).writeText(content)
            git("commit", "-am", message)
            return git("rev-parse", "HEAD").single()
        }
        val first = commit("first\n    // 分发\nsecond\n", "注释")
        val second = commit("first\n    // 分发\n    send();\nsecond\n", "开始分发")
        val deleted = commit("first\nsecond\n", "删除飘屏")
        val head = commit("extra\nfirst\nsecond\n", "移动位置")
        val page = parsePage(git("log", *historyArguments(head, file, 0).toTypedArray()))
        assertEquals(5, page.count)
        val located = locate(page.deletions, tmp.root.resolve(file).readText()).single()
        assertEquals(2, located.gap)
        assertEquals(deleted, located.deletion.commit.hash)
        val prior = git("blame", *previousArguments(located.deletion, file).toTypedArray())
        assertEquals(listOf(first, second), parsePrevious(prior, located.deletion).map { it.hash })
        assertEquals(3, parsePage(git("log", *historyArguments(head, file, 2).toTypedArray())).count)
    }

    @Test
    fun largeBlockKeepsIndentationAndTracksEveryParentLineInOneQuery() {
        init()
        val source = tmp.root.resolve(file)
        val lines = (1..304).map { "\tcall($it);" }
        source.writeText("first\n" + lines.joinToString("\n") + "\nsecond\n")
        git("commit", "-am", "首次添加")
        val initial = git("rev-parse", "HEAD").single()
        source.writeText(source.readText().replace("call(302);", "callLater(302);"))
        git("commit", "-am", "只改第 302 行\n\n正文 & <details>")
        val later = git("rev-parse", "HEAD").single()
        source.writeText("first\nsecond\n")
        git("commit", "-am", "删除整段")
        val item = parsePage(git("log", *historyArguments("HEAD", file, 0).toTypedArray())).deletions.single()
        assertEquals(2, item.oldStart)
        assertEquals("\tcallLater(302);", item.lines[301])
        val previous = parsePrevious(git("blame", *previousArguments(item, file).toTypedArray()), item)
        assertEquals(List(304) { if (it == 301) later else initial }, previous.map { it.hash })
        val details = git("show", *detailsArguments(previous[301]).toTypedArray())
        assertEquals("test@example.org", details.first())
        assertEquals("只改第 302 行\n\n正文 & <details>", details.drop(1).joinToString("\n").trimEnd())
    }

    @Test
    fun onlyFullyReachableLocalTipsAreMarkedAndANewCommitRemovesTheMark() {
        init()
        val remote = "refs/remotes/origin/master"
        fun merged(base: String) = mergedLocalNames(git("for-each-ref", *mergedArguments(base).toTypedArray()), "master")
        git("update-ref", remote, "HEAD")
        git("checkout", "-b", "feat/中文")
        git("commit", "--allow-empty", "-m", "topic")
        git("branch", "-f", "master", "HEAD")
        assertEquals(emptySet(), merged(remote))
        assertEquals(setOf("feat/中文"), merged("refs/heads/master"))
        git("update-ref", remote, "HEAD")
        assertEquals(setOf("feat/中文"), merged(remote))
        git("commit", "--allow-empty", "-m", "more")
        assertEquals(emptySet(), merged(remote))
    }

    @Test
    fun customBranchUsesLocalTrackingSnapshotUntilItDisappears() {
        init()
        val target = MergeTarget("release/发布")
        val remote = "refs/remotes/origin/${target.branch}"
        git("update-ref", remote, "HEAD")
        git("checkout", "-b", target.branch)
        git("commit", "--allow-empty", "-m", "local only")
        git("branch", "topic")
        fun merged(base: MergeTarget): Set<String> {
            val refs = git("for-each-ref", "--format=%(refname)")
            val ref = base.resolve({ "refs/remotes/$it" in refs }, { "refs/heads/$it" in refs })!!
            return mergedLocalNames(git("for-each-ref", *mergedArguments(ref).toTypedArray()), base.branch)
        }
        assertEquals(setOf("master"), merged(target))
        assertEquals(setOf("master", "topic"), merged(target.copy(preferRemote = false)))
        git("update-ref", "-d", remote)
        assertEquals(setOf("master", "topic"), merged(target))
    }
}
