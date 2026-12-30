# Git Prism · Development / 开发

[English](../README.md) · [简体中文](../README.zh.md) · [Local publishing / 本地发布](local-publishing.md)

## Build environment / 构建环境

Git Prism targets IntelliJ IDEA 2026.3.1 (build `263.8311.190`) with the bundled Git plugin and JBR 25. The build uses a local macOS installation. If your installation differs, adjust both paths before running the Gradle wrapper.

项目使用本机 IntelliJ IDEA 2026.3.1、内置 Git 插件和 JBR 25。默认路径适用于 macOS，安装位置不同时请同时调整以下两处。

| File / 文件 | Setting / 配置 | Default / 默认值 |
| --- | --- | --- |
| [build.gradle.kts](../build.gradle.kts) | `ideaHome` | `/Applications/IntelliJ IDEA.app/Contents` |
| [gradle.properties](../gradle.properties) | `org.gradle.java.home` | `/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home` |

## Test and package / 测试与打包

```bash
./gradlew test buildPlugin -x verifyPluginSignature --no-daemon
./gradlew runIde
```

The first command writes a ZIP under `build/distributions/`. Skipping signature verification here prevents an incidental update to a configured local repository. The second starts a sandbox IDE.

第一条命令在 `build/distributions/` 生成普通 ZIP。跳过验签可避免测试时覆盖已配置的本地更新仓库。第二条命令启动独立的 IDEA 沙箱。

## Compatibility / 兼容性

```bash
./gradlew verifyPlugin -x verifyPluginSignature --no-daemon
```

The branches popup and Git Log integrations depend on internal platform APIs. The default verifier fails on `INTERNAL_API_USAGES`. Inspect `build/reports/pluginVerifier/` and test these views in the sandbox before targeting another IDE build.

分支弹窗和 Git Log 界面使用了平台内部 API，默认校验会因 `INTERNAL_API_USAGES` 失败。升级目标 IDE 时，请查阅 `build/reports/pluginVerifier/` 的报告并在沙箱验证这些界面。

### IDE upgrade smoke test / IDEA 升级烟测

Compare `verification-verdict.txt` and the three API usage lists with the previous build. A `Compatible` verdict can coexist with a failed Gradle task. Reflection and deferred Swing callbacks still need runtime checks. Run `./gradlew runIde` with an existing primary worktree, a linked worktree on another branch and an unrelated repository.

对比升级前后的 `verification-verdict.txt` 与内部、实验性、废弃 API 三份清单，分别记录兼容性结论和 Gradle 任务结果。反射字段、弹窗结构与延迟绘制还需在沙箱检查。用已有的主工作树、检出不同分支的关联工作树和独立仓库验证以下场景。

| View / 界面 | Check / 验收要点 |
| --- | --- |
| Git Log | Open two tabs. Confirm Worktree and Paths → Roots share the tab's selection. Check HEAD, text, single, multiple, no roots and reset. / 开两个标签页，确认各自独立。切换单选、多选、取消全选和重置，检查 Worktree 与 Paths → Roots 同步且保留 HEAD 和文本筛选。 |
| Show History | Check file and directory history in both worktrees. Inspect the repository and branch in the reset dialog, then cancel. / 在两个工作树分别查看文件和目录历史，检查同一提交在各根下的引用与操作目标。打开 Reset 对话框核对仓库及分支后取消。 |
| Log & Commit | Expand and collapse the root column, change selections and close one tab. Check labels, colors, file grouping and unrelated roots. / 展开和收起根列，切换筛选后关闭一个标签页。检查剩余页列宽、别名、详情配色及 Commit 文件归属，独立仓库保留原样。 |
| Git toolbar | In each worktree window, filter Log to the other worktree, open a file from it and close all editors. At each step, check the visible branch button and click it to verify the selected repository. / 主工作区和关联工作区各开一个窗口。在每个窗口把 Log 筛到另一个工作区，打开对方文件，再关闭所有编辑器。每一步都检查顶栏按钮文字并点开弹窗，确认默认仓库始终对应本窗口。 |
| Branches | Reopen the popup and submenu. Check native actions, tooltips, merge markers and Open Worktree targets. / 反复打开分支弹窗和子菜单，核对原生操作、提示、合并标记及 Open Worktree 目标。检查 `idea.log` 是否有重复告警或取消异常被记录。 |
| Show Diff from Merge Base | Select two diverged branches in Log and check both Review items next to Show Files Diff. Compare the current branch from the toolbar popup. Verify that staged edits and Log path filters do not affect the native file tree. / 在 Log 双选已分叉的分支，检查 Show Files Diff 旁的两个 Review 方向，再从顶栏弹窗审查当前分支。确认暂存改动和 Log 路径筛选不影响原生文件树。 |

If an enhancement is unavailable, check the native control still works and other enhancements stay usable. / 某项增强不可用时，确认对应原生控件仍可用，其他增强正常，关闭再打开没有重复按钮或残留标记。

## Signed builds / 签名构建

With local publishing enabled, `buildPlugin` also signs, verifies and publishes the ZIP. Follow the [local update guide](local-publishing.md) for prerequisites and testing in a temporary repository.

启用本地发布后，`buildPlugin` 还会执行签名、验签和发布。准备证书及使用临时仓库验证的步骤见[本地签名和更新](local-publishing.md#本地签名和更新)。
