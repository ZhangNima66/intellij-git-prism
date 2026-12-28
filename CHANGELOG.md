# Git Prism · Changelog / 更新日志

[English](README.md) · [简体中文](README.zh.md) · [GitHub Releases](https://github.com/ZhangNima66/intellij-git-prism/releases)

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
