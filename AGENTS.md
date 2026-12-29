# Git Prism — Worktree Synchronization Guide

Synchronizes Git linked worktrees in an IDEA project to VCS Directory Mappings so the Commit tool window can show changes from multiple worktrees.

## Scope

Responsibilities:

- Discover Git linked worktrees.
- Synchronize IDEA VCS Directory Mappings.

Out of scope:

- Creating, deleting, or switching Git worktrees.
- Modifying Git configuration.
- Modifying user configuration for non-linked worktrees.

## State Model

Git Prism's worktree synchronizer is stateless.

Git worktree state is the sole source of truth:

- Do not persist a worktree list.
- Do not record historically created mappings.
- Do not maintain plugin-owned resource state.

Each synchronization computes the desired state from:

- The current Git worktree state.
- The current IDEA Directory Mappings.

## Terminology

- **primary worktree**
    - The non-linked main worktree of a Git repository.

- **linked worktree**
    - `.git` is a file.
    - Its content points to `<commonDir>/worktrees/*`.
    - The worktree can be verified with `git worktree list`.

## Scanning

1. Obtain the current Git roots from IDEA:

    - `getDirectoryMappings()`
    - `getRootsUnderVcs(GitVcs)`

2. Validate every root and resolve its Git common directory:

    - The directory exists.
    - A `.git` entry exists.
    - The Git common directory can be resolved.

3. Deduplicate by common directory. Both primary and linked worktree roots may be scan entry points.

4. Run the following command once for every common directory from any valid root:

```bash
git worktree list --porcelain -z
```

Accept a worktree only when:

* Its path exists.
* Its `.git` entry can be associated with the current common directory.
* It is a valid linked worktree.

Parsing rules:

* Prefer the NUL-delimited output of `--porcelain -z`.
* Some Git versions, such as macOS Apple Git, still emit line-delimited output with `-z`; detect this automatically and fall back to line-delimited parsing.
* Use `GitWorktreeListParser` exclusively. Do not parse worktree command output in another layer.
* Git command errors, non-zero exits, and parse failures must all produce `emptyList()`.
* Subsequent synchronization handles only the list and does not distinguish why it is empty. An empty list enters the mapping diff as an ordinary scan result.
* Do not infer a worktree from its directory name.

## Git Classification Rules

Primary worktree:

```text
.git/
```

Non-linked Git roots such as submodules can also use a `.git` file. Unless their `gitdir` points to `<commonDir>/worktrees/<name>`, they must not be removed as linked worktrees.

Linked worktree:

```text
.git (file)

gitdir: <commonDir>/worktrees/<name>
```

Determining whether a worktree is linked requires reading the `.git` file content.

Do not infer it solely from the directory structure.

## Mapping Updates

Only add or remove linked-worktree paths. Preserve every other mapping unchanged.

### Additions

For paths in the scanned:

```text
linkedWorktreePaths
```

add a mapping when a corresponding Git mapping does not already exist.

### Removals

Remove a current Git mapping when its path:

* Does not exist.

* Has a `.git` entry confirmed as a linked-worktree pointer, but its associated metadata is invalid.

* Is confirmed as a linked worktree but is not in this scan's `linkedWorktreePaths`.

Run the same diff when `linkedWorktreePaths` is empty. Do not add a scan-failure protection branch.

### Preservation

Do not modify:

* Git mappings for non-linked worktrees.
* Primary-worktree and submodule mappings.
* Non-Git mappings.
* User-configured mappings.
* Mapping type, order, or other attributes.

Before updating:

* Return to the EDT and confirm the mapping snapshot is still current.

When changes exist:

* Call `setDirectoryMappings` exactly once.

When no changes exist:

* Do not write mappings.

## Lifecycle

### Startup

Process:

1. Wait for VCS initialization.
2. Scan worktrees.
3. Compute the mapping diff.
4. Update mappings.
5. Create watchers.

### File Watching

Watch:

```text
<commonDir>/worktrees
```

At initialization:

* If `<commonDir>/worktrees` does not exist, watch `<commonDir>` first for `ENTRY_CREATE` only. Move the watcher target after the `worktrees` directory appears.

Events:

* `ENTRY_CREATE`
* `ENTRY_DELETE`

Notes:

* File events only trigger a rescan.
* Do not infer worktree state from the event type.
* Do not update mappings directly from file events.
* Do not infer a worktree from its directory name.

Event flow:

```text
filesystem event
        ->
debounce 500ms
        ->
scan worktrees
        ->
compute mapping diff
        ->
update mappings
```

### Watcher Management

```text
add    = commonDirs - watchedCommonDirs
remove = watched common directories that no longer exist on disk
```

Use a conservative removal policy: remove a watcher only when its common directory no longer exists on disk.
When the worktree list is empty, keep watching resolved common directories that still exist.
Events from stale watchers only trigger an idempotent resynchronization and have no side effects.

### Shutdown

Must:

* Cancel pending tasks.
* Remove listeners.
* Stop watchers.
* Shut down the executor.

## Threading Model

* IDEA VCS API:

    * EDT

* Git commands:

    * Background thread

* File watching:

    * Background thread

* UI and VCS state updates:

    * Return to the EDT

Do not block the EDT.

## Technology Stack

* Kotlin
* IntelliJ Platform Gradle Plugin
* IntelliJ Platform sinceBuild 263.8311.190
* Git4Idea
* `./gradlew` is the only build entry point.

## Tests

Add tests before changing behavior.

Core coverage:

* Correct primary and linked worktree classification.
* Multiple repositories.
* Unchanged preservation of mappings.
* Synchronization after linked worktree creation.
* Synchronization after linked worktree deletion.
* Synchronization after linked worktree moves.
* Synchronization after lock and unlock.
* Invalid worktree cleanup.
* One failing root does not affect other roots.
* Idempotent synchronization.
* Watcher lifecycle.
* Resource release when the project closes.

仅验证时不递增版本号。启用本地仓库后，`buildPlugin` 会触发发布，`verifyPlugin` 也会间接执行打包。使用以下命令跳过签名验证和发布，避免覆盖本地仓库中的版本。

```bash
./gradlew test verifyPlugin buildPlugin -x verifyPluginSignature --no-daemon
./gradlew runIde
```

需要验证签名和发布流程时，运行 `./src/test/local-repository.sh`，脚本使用临时仓库。

## 本地发布

1. 发布新版前，确认 `build.gradle.kts` 的 `version` 高于本地仓库已发布版本。同版本重新打包不会触发 IDEA 更新。
2. Gradle 优先使用 `GIT_PRISM_REPOSITORY_DIR`，否则仅在 `~/.config/git-prism/repository/` 已存在时启用本地发布。未启用时，`buildPlugin` 只生成普通 ZIP。
3. 运行 `./gradlew buildPlugin` 完成打包、签名、验签和发布。发布时不要跳过验签。
4. 根据构建输出中的 `Git Prism repository` 地址检查 `updatePlugins.xml`，确认插件 ID 和版本号与本次构建一致，且下载地址指向对应的 `git-prism-<版本>-signed.zip` 文件。

首次配置后，日常发布无需手动复制 ZIP 或修改 IDEA 更新来源。签名目录默认为 `~/.config/git-prism/signing/`，可用 `GIT_PRISM_SIGNING_DIR` 覆盖。禁止将签名私钥或密码提交到 Git。详见 [本地签名和更新](docs/local-publishing.md#本地签名和更新)。

## AI Change Rules

Before making changes:

* Read the relevant tests.
* Preserve the existing architecture.

Do not:

* Bypass or duplicate `GitWorktreeListParser` by introducing a second parser for Git worktree command output.
* Bypass Git4Idea.
* Introduce unrelated dependencies.
* Persist worktree information in plugin-owned state.
* Modify mappings for non-linked worktrees.

## Commit Convention

Use Conventional Commits.

Each commit must have a single purpose.
