# Git Prism · Changelog / 更新日志

[English](README.md) · [简体中文](README.zh.md) · [GitHub Releases](https://github.com/ZhangNima66/intellij-git-prism/releases)

## 0.14.0

- Use **Show Diff from Merge Base** to review either of two selected branches in Git Log or the current branch from the toolbar’s Git popup. The native file tree shows committed changes only.
- 在 Git Log 双选分支后使用 **Show Diff from Merge Base** 审查其中任一分支，或从顶栏 Git 弹窗审查当前分支。原生文件树仅展示已提交的变化。

## 0.13.1

- Fixed missing file names in **Project → Worktrees** when plugins such as `.ignore` check file status. Names appear immediately, and Git status colors update in the background.
- 修复启用 `.ignore` 等插件后 **Project → Worktrees** 可能只显示图标的问题。文件名立即显示，Git 状态颜色在后台查询完成后更新。

## 0.13.0

- Filter **Changes** and **Unversioned Files** together in **Commit → Worktree**. Native Commit and AI Commit use the checked changes in the visible scope. Git Log keeps its own filter.
- Choose **Worktrees** from the **Project** window to browse and edit files in another worktree without importing its modules. Folders load on demand.
- Optionally hide `.claude/worktrees` in the native **Project** view under **Settings → Tools → Git Prism → 工作树**. This setting defaults to off for each project.

- 通过 **Commit → Worktree** 同时筛选 **Changes** 与 **Unversioned Files**。原生提交和 AI Commit 使用筛选范围内勾选的改动，Git Log 仍可独立筛选。
- 在 **Project** 窗口切换到 **Worktrees**，按需展开目录，在当前窗口浏览和编辑其他工作树的文件，无需导入其模块。
- 在 **Settings → Tools → Git Prism → 工作树** 可按项目隐藏原生 **Project** 视图中的 `.claude/worktrees` 目录，默认关闭。

## 0.12.1

- The Git toolbar now shows the branch of the worktree open in the current window, even after you open a file from another worktree or close all editors. The branches popup defaults to the same worktree. Git Log filters remain independent.
- 修复打开其他工作区的文件或关闭所有编辑器后，顶栏可能显示其他工作区分支的问题。顶栏和分支弹窗默认选中当前窗口所属的工作区，Git Log 仍可独立筛选。

## 0.12.0

- Open **Tools → Git Prism** to inspect worktrees, directory mappings and file watchers, or run a manual sync. Opening and refreshing the diagnostics window are read-only.
- Choose `master`, `main` or a custom base for merged branch markers under **Settings → Tools → Git Prism → Git 提示**. Projects can override the defaults. Git Prism still checks `origin/master` first by default.
- Moving, locking or unlocking a linked worktree now triggers a rescan. Existing directories keep their mappings when Git Prism cannot confirm a linked worktree, including submodules with missing metadata.
- Git Log, Changes and branch popup enhancements can fall back to native controls independently when the IDE changes.

- 在 **Tools → Git Prism** 查看工作树、目录映射和文件监听状态，或手动重新同步。打开和刷新诊断窗口只读取状态。
- 在 **Settings → Tools → Git Prism → Git 提示** 为合并标记选择 `master`、`main` 或自定义基准，支持按项目覆盖。默认仍优先使用 `origin/master`。
- 移动、锁定或解锁关联工作树后自动重新扫描。目录仍存在且无法确认为关联工作树时保留原映射，包括元数据缺失的子模块。
- IDEA 界面发生变化时，Git Log、Changes 和分支弹窗中的增强功能可分别退回原生控件。

## 0.11.3

- Git Log’s Worktree menu now shares multi-selection with Paths → Roots and preserves the branch filter. Uncheck all roots to show an empty log. The primary worktree appears first as `primary`, and root colors match across the log, file tree and commit details.
- Git Log 的 Worktree 与 Paths → Roots 共享多选状态，保留分支筛选条件。取消全部勾选后日志为空。主工作区更名为 `primary` 并排在首位，日志、文件树和提交详情中的工作区配色保持一致。

## 0.11.2

- Git Prism now clears recognized linked worktree mappings when you close a project, quit IDEA, or disable or uninstall the plugin. This includes mappings added manually. Worktree files and branches stay intact.
- 正常关闭项目、退出 IDEA、禁用或卸载插件时，自动清理已识别的关联工作树映射，包括手动添加的映射。保留工作目录、文件和分支。

## 0.11.1

- Added a local IDEA plugin repository for signed builds. The build verifies the signature, copies the ZIP and atomically replaces the update index. [Setup guide](docs/local-publishing.md#local-signing-and-updates)
- 支持通过本地 IDEA 插件仓库更新。构建验签通过后先复制签名 ZIP，再原子替换更新索引。[配置步骤](docs/local-publishing.md#本地签名和更新)

## 0.11.0

- Introduced Git Prism under the independent plugin ID `io.github.zhangnima66.gitprism`. Grouped AI Commit and Git hints under **Settings → Tools → Git Prism**. [Migration guide](docs/usage.md#migrating-from-worktree-lens)
- 插件更名为 Git Prism，使用独立 ID。AI Commit 和 Git 提示归入同一个设置分组，首次使用可沿用旧版配置。[迁移说明](docs/usage.zh.md#从-worktree-lens-迁移)

## Earlier milestones / 早期版本

| Version | English | 简体中文 |
| --- | --- | --- |
| 0.8–0.10 | Explore deleted lines, page through history and expand full blocks in the editor. | 在编辑器展开整段已删除代码，查看删除前的批注，分页追溯历史。 |
| 0.7 | See inline blame and merged branch indicators. | 显示当前行提交信息和本地分支合并标记。 |
| 0.5–0.6 | Draft messages from checked changes, switch AI profiles and see worktree branch labels. | 根据勾选的变更起草提交信息，切换 AI 配置，在变更列表显示工作树分支标签。 |
| 0.2–0.4 | Filter Git Log by worktree and open mapped worktrees from the branches popup. | 按工作树筛选 Git Log，从分支弹窗打开已映射的工作树。 |
