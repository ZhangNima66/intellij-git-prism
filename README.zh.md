<p align="center">
  <img src="assets/logo.svg" width="88" alt="Git Prism">
</p>

<h1 align="center">Git Prism</h1>

<p align="center">
  在 IntelliJ IDEA 中查找被删的代码，追溯提交，查看多个工作树的改动。
</p>

<p align="center">
  <a href="README.md">English</a> · <strong>简体中文</strong> ·
  <a href="https://github.com/ZhangNima66/intellij-git-prism/releases/latest">下载插件</a> ·
  <a href="docs/usage.zh.md">使用指南</a> · <a href="CHANGELOG.md">更新日志</a>
</p>

## 谁删了这段代码？

以前订单满 50 免运费，现在这条规则去哪了？在编辑器行号上右键选择 **Annotate with Git Blame (Include Deleted Lines)**，点击 `−3`，就能在原处展开删掉的三行。

![在运费计算方法中展开已删除的免运费条件，蓝色批注指向 Sam，红色批注指向 Alex](assets/screenshots/deleted-lines.png)

**蓝色批注**指向 Sam 删除规则的提交，**红色批注**指向 Alex 在删除前最后修改各行的提交。点击批注跳转到 Git Log，右键可查看 Diff。预览只读，文件内容和行号保持不变。

插件只展示纯删除块。遇到改名会停止追溯，无法确定位置的记录可在 **Deleted Lines History…** 中查找。[查看追溯范围与快捷键](docs/usage.zh.md#查看历史删除行)

## 安装与更新

1. 从 [GitHub Releases](https://github.com/ZhangNima66/intellij-git-prism/releases/latest) 下载 `git-prism-<版本>-signed.zip`，保留 ZIP 原样。如果装过 Worktree Lens，请先停用它。[迁移说明](docs/usage.zh.md#从-worktree-lens-迁移)
2. 在 IDEA 打开 **Settings → Plugins → ⚙ → Install Plugin from Disk…**，选择签名 ZIP。插件使用自签名证书，若出现信任提示，请先核对发布页的 SHA-256。
3. 按提示重启。在 **Settings → Tools → Git Prism** 下展开 **AI Commit** 和 **Git 提示**。从 GitHub 更新时，再次从磁盘安装新版 ZIP 即可。

当前版本以 **IntelliJ IDEA 2026.3.1**（最低构建号 `263.8311.190`）为目标，需要 Git 和内置 Git 插件。部分界面依赖 IDEA 内部 API，其他版本的兼容性尚未验证。

## 在编辑器里查看当前行提交

把光标移到一行代码上，行末就会显示作者、时间和提交摘要。未提交的行显示 `You • Uncommitted changes`。可在 **Git 提示** 中单独关闭。

<img src="assets/screenshots/inline-blame.png" width="720" alt="当前行末尾显示 Alex、提交日期和免运费规则的摘要">

## 识别已经合并的分支

在分支弹窗和 Git Log 侧栏中，分支名后的灰色合并图标表示该分支的最新提交已包含在基准历史中。图中 `done` 已合并。

<img src="assets/screenshots/merged-branches.png" width="375" alt="分支弹窗中 done 旁的合并标记">

默认先看本机的 `origin/master`，缺少时回退到本地 `master`，不会自动改用 `main`。在 **Git 提示** 里可以选 `main` 或自定义分支，设置是否优先使用远程分支，也可以[为当前项目单独设置基准](docs/usage.zh.md#当前行-blame-与分支合并标记)。插件不会主动拉取。Squash 或 cherry-pick 后可能没有标记。

## 审查分支自共同祖先以来的改动

在 **Git → Log → Branches** 中双选两个分支，右键选择 **Show Diff from Merge Base → Review 目标分支**。IDEA 会打开原生文件树，可以逐文件查看 Diff。也可以在顶部分支弹窗中选中基准分支，直接审查当前分支。[比较方向与合并示例](docs/usage.zh.md#从共同祖先审查分支)

## 在一个窗口查看多个工作树

Git Prism 自动将 Git 报告的关联工作树同步到 IDEA 的 **VCS Directory Mappings**。在 **Commit → Changes** 中按仓库分组，就能按颜色、短名称和分支标签区分改动。打开文件即可查看差异。

在 **Commit → Worktree** 中勾选要查看的工作树，或按住 ⌘（Windows 和 Linux 上用 Ctrl）点击只看一个。**Changes** 和 **Unversioned Files** 一起过滤，点击 **×** 恢复全部。[提交范围与筛选规则](docs/usage.zh.md#commit-工作树筛选)

<img src="assets/commit-window.png" width="490" alt="Changes 按四个工作树分组并显示当前分支标签">

从 **Project** 窗口左上角的下拉菜单选择 **Worktrees**，就能浏览其他工作树中的全部代码。双击文件可在当前窗口编辑，无需导入另一个项目。[浏览工作树文件](docs/usage.zh.md#浏览工作树文件)

在 **Git → Log → Worktree** 勾选一个或多个工作树。勾选状态与 **Paths → Roots** 同步，保留当前分支筛选条件。插件不会创建、删除或切换工作树。[多工作树操作说明](docs/usage.zh.md#多工作树变更)

## 用 AI 起草提交信息（可选）

在 **AI Commit** 中配置模型和 API Key。在 IDEA 原生 **Commit** 窗口勾选变更，点击提交信息旁的星光按钮，就能获得可编辑的草稿。右键按钮可切换配置。没有勾选时无法生成，提交和推送由你确认执行。

<img src="assets/screenshots/ai-commit.png" width="740" alt="Git Prism 的 AI Commit 子设置页，可选择配置、模型、协议和提交语言">

**发送前请检查勾选内容。** 生成时，插件把提示词、相对路径和勾选的文本差异（含新文件）发给你配置的服务。二进制文件会跳过，超过 10 万字符需再次确认。API Key 保存在 IDEA Password Safe。测试连接只发送固定短句。其他功能无需配置 AI。

---

[使用指南](docs/usage.zh.md) · [开发与测试](docs/development.md) · [本地签名和更新](docs/local-publishing.md#本地签名和更新) · [MIT 许可](LICENSE)

Git Prism 由 [ZhangNima66](https://github.com/ZhangNima66) 独立维护，基于 shixianqin 的 [Worktree Lens](https://github.com/shixianqin/intellij-worktree-lens) 开发。插件保留原作者版权声明。
