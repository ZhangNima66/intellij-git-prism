package io.github.zhangnima66.gitprism.diagnostics

import git4idea.GitVcs
import io.github.zhangnima66.gitprism.git.RepositoryInspection
import io.github.zhangnima66.gitprism.sync.MappingPreview
import io.github.zhangnima66.gitprism.util.realOrNormalized
import io.github.zhangnima66.gitprism.vcs.VcsRootMapping
import java.nio.file.Path

internal data class WorktreeDiagnostics(
    val summary: String,
    val rows: List<WorktreeRow>,
    val details: String,
)

internal data class WorktreeRow(
    val repository: String,
    val git: String,
    val mapping: String,
    val change: String,
    val path: String,
)

/** Runs on the sync worker. Only display strings cross back to the dialog. */
internal fun worktreeDiagnostics(preview: MappingPreview, targets: Map<Path, Path>?): WorktreeDiagnostics {
    val (mappings, scan, plan) = preview
    val repositories = scan.inspections.filterIsInstance<RepositoryInspection.Valid>()
    val unresolved = scan.inspections.filterIsInstance<RepositoryInspection.Invalid>()
    val added = if (plan == null) emptyList() else plan - mappings.toSet()
    val removed = if (plan == null) emptyList() else mappings - plan.toSet()
    val issues = unresolved.size + repositories.count { it.worktrees.isEmpty() }
    val summary = buildList {
        if (issues > 0) add("扫描异常 $issues")
        add("仓库 ${repositories.size}")
        add("Git 列出 ${repositories.sumOf { it.worktrees.size }}（关联 ${scan.linkedWorktreePaths.size}）")
        add("Git 映射 ${mappings.count { it.vcs == GitVcs.NAME }}")
        add("待新增 ${added.size}")
        add("待移除 ${removed.size}")
    }.joinToString("     ")

    val byPath = mappings.groupBy { it.realPath() }.toMutableMap()
    val additions = added.mapNotNull { it.realPath() }.toSet()
    val rows = mutableListOf<WorktreeRow>()
    val details = StringBuilder()
    if (repositories.isEmpty()) details.appendLine("未解析到 Git 仓库。")
    for ((index, repo) in repositories.withIndex()) {
        val number = "#${index + 1}"
        details.appendLine("$number  ${repo.commonDir}")
        details.appendLine("     文件监听  ${watchDescription(repo.commonDir, targets)}")
        if (repo.worktrees.isEmpty()) {
            details.appendLine("     无法确认 Git 工作树列表（命令失败、输出为空或解析失败）  ${repo.root}")
        }
        for (tree in repo.worktrees) {
            val path = tree.path.realOrNormalized()
            val kind = when {
                tree.prunable -> "可清理"
                path in scan.invalidWorktreePaths -> "校验失败"
                path in scan.linkedWorktreePaths -> "关联"
                path in scan.primaryWorktreePaths -> "主工作树"
                else -> "未知"
            }
            val matches = byPath.remove(path).orEmpty()
            for (mapping in matches) {
                rows += mapping.row(number, kind, path, mapping in removed)
            }
            if (matches.isEmpty() || path in additions) {
                val change = if (path in additions) "新增" else "—"
                rows += WorktreeRow(number, kind, "无显式映射", change, path.toString())
            } else if (path in scan.linkedWorktreePaths && matches.none { it.vcs == GitVcs.NAME }) {
                rows += WorktreeRow(number, kind, "缺少 Git", "映射冲突", path.toString())
            }
        }
    }
    for (root in unresolved) details.appendLine("无法确认 Git 根目录  ${root.root}")
    targets?.forEach { (common, target) ->
        if (common !in scan.commonDirs) details.appendLine("扫描范围外保留的监听  $target")
    }
    for ((path, remaining) in byPath) {
        for (mapping in remaining) {
            val git = when {
                mapping.directory.isEmpty() || mapping.vcs != GitVcs.NAME -> "—"
                path in scan.invalidRootPaths -> "无效根目录"
                else -> "未列出"
            }
            rows += mapping.row("—", git, path, mapping in removed)
        }
    }
    return WorktreeDiagnostics(summary, rows, details.toString().trimEnd())
}

private fun watchDescription(common: Path, targets: Map<Path, Path>?): String =
    when (val target = targets?.get(common)) {
        null -> if (targets == null) "未知" else "未注册"
        common -> "已注册 $target（等待 worktrees 创建）"
        else -> "已注册 $target"
    }

private fun VcsRootMapping.realPath(): Path? = directory.takeIf { it.isNotEmpty() }?.let {
    runCatching { Path.of(it).realOrNormalized() }.getOrNull()
}

private fun VcsRootMapping.row(repository: String, git: String, path: Path?, removed: Boolean): WorktreeRow {
    val display = when {
        directory.isEmpty() -> "<Project>（项目默认）"
        path == null || directory == path.toString() -> directory
        else -> "$path  ←  $directory"
    }
    return WorktreeRow(repository, git, vcs.ifEmpty { "无 VCS" }, if (removed) "移除" else "保留", display)
}
