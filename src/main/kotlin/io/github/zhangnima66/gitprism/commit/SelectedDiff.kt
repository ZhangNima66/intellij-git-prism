package io.github.zhangnima66.gitprism.commit

import com.intellij.openapi.diff.impl.patch.IdeaTextPatchBuilder
import com.intellij.openapi.diff.impl.patch.PatchLine
import com.intellij.openapi.diff.impl.patch.TextFilePatch
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.ProjectLevelVcsManager
import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vcs.changes.CurrentContentRevision
import com.intellij.openapi.vcs.impl.PartialChangesUtil
import com.intellij.vcs.commit.CommitWorkflowUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.file.Path

internal fun CommitWorkflowUi.hasSelection() = hasSelection(getIncludedChanges(), getIncludedUnversionedFiles())

internal fun confirmDiffSize(length: Int, confirm: (Int) -> Boolean) =
    length <= 100_000 || confirm(length)

// 在 EDT 获取勾选快照，保留 ChangeListChange，避免丢掉 IDEA 的部分提交信息。
internal suspend fun CommitWorkflowUi.selectedDiff(project: Project): String {
    val changes = getIncludedChanges() + getIncludedUnversionedFiles().filterNot { it.isDirectory }.map {
        Change(null, CurrentContentRevision.create(it))
    }
    val manager = ProjectLevelVcsManager.getInstance(project)
    val groups = linkedMapOf<Path, MutableList<Change>>()
    for (change in changes) {
        val file = (change.afterRevision ?: change.beforeRevision ?: continue).file
        if (file.isDirectory || file.fileType.isBinary) continue
        val root = manager.getVcsRootObjectFor(file)
        if (root?.vcs?.name != "Git") throw CommitError("请选择 Git 仓库中的变更。")
        val tracker = PartialChangesUtil.getPartialTracker(project, change)
        if (tracker != null && !tracker.isOperational()) throw CommitError("IDEA 正在更新局部变更，请稍后重试。")
        groups.getOrPut(root.path.toNioPath()) { mutableListOf() }.add(change)
    }

    return withContext(Dispatchers.IO) {
        val diff = StringBuilder()
        for ((index, entry) in groups.entries.withIndex()) {
            val (root, selected) = entry
            // 同一文件可能出现在多个 changelist，必须一起传给 IDEA 的 partial commit 处理逻辑。
            for (fileChanges in selected.groupBy { (it.afterRevision ?: it.beforeRevision)!!.file }.values) {
                ensureActive()
                val patches = IdeaTextPatchBuilder.buildPatch(project, fileChanges, root, false, true)
                for (patch in patches.filterIsInstance<TextFilePatch>()) {
                    if (groups.size > 1) diff.appendLine("Repository " + (index + 1))
                    diff.appendPatch(patch)
                }
            }
        }
        if (diff.isBlank()) throw CommitError("没有可用于生成提交信息的文本变更。")
        diff.toString()
    }
}

internal fun StringBuilder.appendPatch(patch: TextFilePatch) {
    appendLine("--- " + if (patch.isNewFile) "/dev/null" else patch.beforeName)
    appendLine("+++ " + if (patch.isDeletedFile) "/dev/null" else patch.afterName)
    for (hunk in patch.hunks) {
        appendLine("@@ -" + (hunk.startLineBefore + 1) + " +" + (hunk.startLineAfter + 1) + " @@")
        for (line in hunk.lines) {
            when (line.type) {
                PatchLine.Type.ADD -> append('+').appendLine(line.text)
                PatchLine.Type.REMOVE -> append('-').appendLine(line.text)
                PatchLine.Type.CONTEXT -> Unit
            }
        }
    }
}
