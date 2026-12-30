package io.github.zhangnima66.gitprism.review

import git4idea.commands.GitCommand
import git4idea.commands.GitCommandResult

internal data class Review(val base: String, val target: String) {
    private fun short(ref: String) = ref.substringAfter('/').substringAfter('/')
    private val sameName = short(base) == short(target)
    val targetLabel get() = if (sameName) target else short(target)
    val baseLabel get() = if (sameName) base else short(base)
}

private fun branch(ref: String) = ref.startsWith("refs/heads/") || ref.startsWith("refs/remotes/")

internal fun reviewDirections(a: String, b: String): List<Review> {
    if (a == b || !branch(a) || !branch(b)) return emptyList()
    return listOf(Review(b, a), Review(a, b))
}

internal fun currentReview(selected: String, current: List<String?>): Review? {
    val target = current.distinct().singleOrNull() ?: return null
    if (!target.startsWith("refs/heads/") || !branch(selected) || selected == target) return null
    return Review(selected, target)
}

// A row may represent several repositories, or just one checkout under a repository node.
internal fun <T> reviewRoots(groups: Collection<List<T>>, base: List<T>, target: List<T>): List<T> =
    groups.mapNotNull { group ->
        if (group.none { it in base }) return@mapNotNull null
        group.firstOrNull { it in target && it in base } ?: group.firstOrNull { it in target }
    }

internal data class ReviewSnapshot(val base: String, val target: String, val starts: List<String>)
internal class ReviewFailure(message: String) : Exception(message)

private val objectId = Regex("[0-9a-f]{40}|[0-9a-f]{64}")

internal class MergeBase(private val run: (GitCommand, List<String>) -> GitCommandResult) {
    fun resolve(review: Review): ReviewSnapshot {
        // Resolve both full refs in one enumeration. A short revision could resolve to a same-named tag.
        val refs = output(GitCommand.FOR_EACH_REF, "--format=%(objectname) %(objecttype) %(refname)",
            "--", review.base, review.target)
        fun tip(ref: String): String = refs.singleOrNull { it.endsWith(" commit $ref") }
            ?.substringBefore(' ')?.takeIf(objectId::matches)
            ?: throw ReviewFailure("分支 $ref 已不存在或未指向有效提交，请刷新分支列表。")
        val base = tip(review.base)
        val target = tip(review.target)
        if (base == target) return ReviewSnapshot(base, target, listOf(target))

        val result = run(GitCommand.MERGE_BASE, listOf("--all", base, target))
        if (result.exitCode == 1 && result.errorOutput.isEmpty()) {
            if (output(GitCommand.REV_PARSE, "--is-shallow-repository").singleOrNull() == "true") {
                throw ReviewFailure("浅克隆的本地历史不足以确定共同祖先，请补全历史后重试。")
            }
            throw ReviewFailure("两个分支没有共同祖先。")
        }
        val starts = result.checked(GitCommand.MERGE_BASE)
        if (starts.isEmpty() || !starts.all(objectId::matches)) throw ReviewFailure("Git 未返回有效的共同祖先。")
        return ReviewSnapshot(base, target, starts)
    }

    fun hasChanges(start: String, target: String): Boolean {
        val trees = output(GitCommand.REV_PARSE, "$start^{tree}", "$target^{tree}")
        if (trees.size != 2 || !trees.all(objectId::matches)) throw ReviewFailure("无法读取提交的文件树。")
        return trees[0] != trees[1]
    }

    private fun output(command: GitCommand, vararg args: String) = run(command, args.toList()).checked(command)

    private fun GitCommandResult.checked(command: GitCommand): List<String> {
        if (!success()) throw ReviewFailure("git ${command.name()} 执行失败（$exitCode）。$errorOutputAsJoinedString")
        return output
    }
}
