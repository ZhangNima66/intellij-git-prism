# Git Prism user guide

[Back to README](../README.md) · [简体中文](usage.zh.md)

## Migrating from Worktree Lens

Git Prism has its own plugin ID, `io.github.zhangnima66.gitprism`. Disable Worktree Lens before installing Git Prism so only one synchronizer manages the project. Keep the previous settings file and Password Safe entries.

When AI Commit first loads without Git Prism settings, it imports profiles, selection and language from the local Worktree Lens build. Imported profiles read their previous keys on demand. Applying edits for the first time copies retained keys into Git Prism. Clearing or replacing a key leaves the original credential intact. Git hints and submenu expansion preferences inherit previous values until changed.

## Inspect deleted lines

1. Right-click a line number in a local Git file and choose **Annotate with Git Blame (Include Deleted Lines)**. Only the current mode is checked. Choose **Annotate with Git Blame** to switch to standard blame, or click the checked mode to close annotations. Standard blame does not query deletions.
2. Click a marker such as `−2` to reveal the two deleted lines. The blue annotation beside the controls identifies the deletion commit. Each red annotation identifies the last change to that line before deletion. Hover and move into the tooltip to select and copy text. Click the hash or the annotation to open Git Log. Right-click the annotation to show the diff, open Git Log or copy the hash. Shift-click for the diff or use ⌘-click or Ctrl-click to copy the hash.
3. Located blocks expand in full with no fixed line limit. Click to place the caret, drag to select and copy code in the read-only preview. Click a line to see inline blame if enabled. Use `1/2 ›` to cycle through deletions at the same location.
4. Right-click the annotations and choose **Deleted Lines History…** or click **全部记录** to search loaded records, inspect deletions with uncertain locations or load older changes. Click **收起** or the same marker to collapse. Closing Annotate removes the deletion markers as well.

Each page covers up to 20 non-merge changes to the current path in HEAD history. Only pure deletions are shown. Blank-only changes, imports and replacements are skipped. A move can still appear as a deletion. History stops at file creation or a rename. Changes made only in a merge commit are excluded.

Locations are inferred from nearby code in the current document, including unsaved edits. Repetition, refactoring and restored code can affect accuracy. Ambiguous records stay in the history list. Expanding a deletion leaves file contents and line numbers intact.

## Inline blame and merged branches

Both hints are on by default, including in single-repository projects. Toggle them independently for all projects in **Settings → Tools → Git Prism → Git 提示**.

- **Inline blame** shows the author, time and commit subject at the end of the current line. Dates follow your local calendar, displayed as `Today 14:32`, `Yesterday 16:20` or `2025-03-19`. Modified lines show `You • Uncommitted changes`. Scroll horizontally to read the hint on long lines. Labels are capped at 120 characters.
  Queries include unsaved edits and run after a 60 ms pause when moving between lines or a 300 ms pause after editing. The last 100 lines viewed in the active file are cached in memory. Hits appear immediately. Switching files, editing the document or changing HEAD invalidates the cache.
- **Merged branches** have a small gray merge icon after their local branch names in the Git Log sidebar and the top Git branches popup, including Recent. Hover over a row to see the actual refs used.

Configure the merge base in **Git 提示**. Click **Apply** or **OK** to refresh the markers.

1. Under **默认合并基准** (default base), choose `master`, `main` or **自定义** (custom). Enter a short branch name such as `develop` or `release/1.0`, without an `origin/` or `refs/` prefix.
2. **优先使用对应的远程分支** (prefer the corresponding remote branch) is on by default. Git Prism first checks the local snapshot of `origin/master`, then local `master` if that ref is missing. It never switches to `main` automatically. Choosing `main` checks `origin/main`, then `main`. Custom branches follow the same rule. Clear the checkbox to use only the named local branch. A repository with no matching base shows no markers.
3. Clear **当前项目跟随默认设置** (follow defaults for this project) to override both options for the current project. Check it again and apply to remove the override and follow future default changes.

Git Prism never fetches or pulls for these hints. Markers refresh when the IDE detects repository changes. Worktrees of the same repository share a single query. A marker requires the branch tip to be reachable from the base in every repository represented by the row. The plugin skips the selected base branch itself, remote branches, tags and unknown states. Squash merges and cherry-picks may incorporate the changes without preserving the original commits, so those branches may remain unmarked.

## Review from the merge base

- Select two local or remote-tracking branches in **Git → Log → Branches**, then right-click and choose **Show Diff from Merge Base**. **Review feature** compares the common ancestor with the tip of `feature`. Choose the other branch to review its changes. Neither branch needs to be checked out.
- To review the current branch, select the base in the toolbar’s Git popup and click **Show Diff from Merge Base**. If HEAD is detached or the affected roots have different current branches, use a specific repository or select two branches in Log.

Suppose `feature` forked from `main` at C and later merged E from `main`. Now `main` points to F and `feature` points to I. Reviewing `feature` compares E → I. Reviewing `main` compares E → F. The final changes include conflict resolutions and any differences introduced by other merged branches.

Open files in the native **Changes Between** tree to inspect their diffs. The comparison covers the entire repository and ignores Log path filters, staged changes and working tree edits. Remote-tracking refs use their locally recorded tips. Worktrees of the same repository count once. If multiple repositories or best common ancestors qualify, choose one in the dialog. The comparison stops if no common ancestor is available.

## AI commit messages (optional)

1. Open **Settings → Tools → Git Prism → AI Commit**. Select OpenAI (GPT-6.3 Astra, GPT-6.2 Sol or GPT-6 Luna) or DeepSeek (Flash or V4 Pro), then choose a model and reasoning effort. The default omits reasoning parameters. Switching models or protocols resets unsupported effort levels to the default.
2. Use the official URL or select a gateway protocol and enter its API prefix (such as `https://relay.example.com/v1`) or full endpoint. Remote services require HTTPS. Localhost also accepts HTTP. IDEA Password Safe stores keys separately by profile and endpoint. Leave the key blank to reuse the saved credential for that profile and endpoint.
   Selecting and saving a preset works offline. **Test Connection** sends a short fixed prompt with the selected model and effort. Gateways must accept the preset model IDs. Existing custom model IDs remain usable until you switch to a preset.
3. Check changes in the native **Commit** window and click the sparkle button next to the message. A Conventional Commits draft streams into the editor. Chinese is the default language. Review and edit the draft, then commit or push through IDEA.

Add, duplicate, rename or delete profiles at the top of Settings. Edits and connection tests do not save automatically. Click **Apply** or **OK** to save all changes and activate the selected profile across all projects, including after restart. The commit language is global. Existing settings become the default profile on upgrade. Copies inherit the key for the same endpoint and keep independent credentials after saving. Enter a new key when changing endpoints. Applying a deletion also removes that profile’s credential.

Hover over the sparkle button to see the active profile name in the tooltip title. Right-click to choose a saved profile by name or manage profiles. Selecting a profile closes the menu and takes effect immediately across all projects. Switching leaves the editor intact and sends no requests. A generation already in progress keeps its original configuration.

Titles follow `type(scope): summary` with one required lowercase English scope. Use hyphens between words. A title alone is valid for simple changes. For non-trivial changes, the prompt asks for a brief body covering key details beyond the summary. If the model includes details, the plugin adds a blank line and formats the details as `- ` bullets after streaming. An invalid title restores the original draft.

With no changes checked, right-click is still available and left-click generation is disabled. Click again to stop and restore the draft. Manual edits are preserved. The prompt includes relative paths and checked text changes, including selected new files. Multiple roots produce one message. Binary files are skipped. If the diff exceeds 100,000 characters, the plugin shows its size and asks for confirmation. Continue to send the full diff or cancel to keep the draft without sending anything. Check for sensitive data before sending changes to your provider.

## Review worktrees

1. Open the primary worktree as an IntelliJ IDEA project.
2. Create a linked worktree with your usual Git workflow:

   ```bash
   git worktree add -b feature-branch ../my-feature
   ```

3. Open IDEA's built-in Commit tool window. Changes from the linked worktree appear there as an additional Git root.

Creating or removing a linked worktree triggers synchronization automatically. Restarting IDEA is not required. While waiting for `.git/worktrees`, the plugin ignores creation events for other files and directories under `.git`.

When you close a project or quit IDEA normally, Git Prism removes mappings for linked worktrees recognized by Git4Idea before IDEA saves the project. Disabling or uninstalling the plugin also cleans up open projects. **This includes linked worktree mappings you added manually.** Your directories, branches and files stay intact. Reopening the project with Git Prism enabled registers linked worktrees again.

Git Prism leaves closed projects untouched. To clean up mappings from older versions, reopen the project with Git Prism enabled and close it normally. After an unexpected exit or if Git4Idea has not recognized a directory, check Settings → Version Control → Directory Mappings for remaining entries.

## Diagnose and resync worktrees

Open **Tools → Git Prism → 工作树诊断…** or search for `Git Prism Worktree Diagnostics` in **Find Action**. Match the repository numbers to compare Git's worktrees and resolved paths with IDEA Directory Mappings. **新增** and **移除** preview mapping additions and removals. Opening the window and clicking **刷新** (Refresh) each read one snapshot without polling.

The lower pane lists Git common directories and registered watch targets. Git Prism watches the common directory while waiting for `worktrees` to appear. **未注册** means no registration was found. **未知** means registration information is unavailable. Registration alone cannot confirm event delivery.

Choose **重新同步** in the window or **Tools → Git Prism → 重新同步工作树** to run the usual synchronization and see a fresh snapshot. Check any unreadable Git lists first. Command or parsing errors count as empty lists and can remove linked worktree mappings from IDEA. Working directories and Git configuration stay intact.

## Browse worktree files

When multiple mapped worktrees share a repository, choose **Worktrees** from the view menu at the top left of the **Project** window. It initially prefers a worktree outside the current window. Use the selector to switch directories and hover over it for the full path. The Git branch, Commit filter and Git Log filter stay unchanged.

- Double-click a file or press Enter to edit it directly in its worktree. Colors and context actions follow IDEA’s Git status and native file support. Use **Show Diff** on modified files. IDEA determines whether **Local History** is available.
- Folders load as you expand them. The tree omits `.git` and does not follow directory symlinks. Each worktree keeps its expanded folders for this session. Use the refresh button to reload open folders after external changes.
- Git Prism adds no content roots or modules. Completion and navigation can use the current project's index. Open the other worktree separately for full code analysis on that branch.

Under **Settings → Tools → Git Prism → 工作树**, you can hide the project’s `.claude/worktrees` folder in the native **Project** view. This project setting defaults to off. It hides the whole folder in that view, including unmapped files. It leaves files on disk, indexing exclusions and VCS mappings intact.

## Commit worktree filter

When multiple mapped worktrees share a repository, **Worktree** appears next to View Options in the **Commit** toolbar. All roots are visible by default. The filter covers both **Changes** and **Unversioned Files**, even with repository grouping off.

- Click rows to toggle worktrees. Hold ⌘ (Ctrl on Windows and Linux) and click to show just one. Unchecking all rows shows **No roots**. Click **×** to restore all roots.
- The file checkboxes control what you commit. Native Commit and AI Commit use only checked files and hunks in the current scope. Changing the filter leaves other worktrees’ checkboxes alone. Review the selection after restoring all roots.
- Switching worktrees during AI generation stops the request and preserves manual edits. The filter stays fixed while a native commit runs.
- If the filtered unversioned files still exceed IDEA’s tree limit, the panel shows the filtered count. The separate **Browse** dialog keeps IDEA’s project-wide scope.
- This filter is independent of Git Log. Reopening the project or removing all selected worktrees restores the default view.

## Git Log filter

When two or more mapped worktrees share a repository, **Worktree** appears before **Branch** in Git → Log. It lists the same roots as **Paths → Roots** and shares the selection in the current tab. Each worktree shows its checked-out branch or short detached HEAD revision.

- Click a row to toggle its rounded checkbox. Hold ⌘ (Ctrl on Windows and Linux) and click to show only that root.
- Uncheck every root to show **No roots** and an empty log. Click **×** to restore all roots.
- Selecting roots replaces any file or folder filter in Paths. Branch, user, date and search filters stay in place. Choose **HEAD** in Branch to follow each worktree’s current checkout.

## Names, colors and order

- The primary worktree (`primary`) comes first in green. Other worktrees follow in natural display-name order, with `task2` before `task10`. Linked roots use path-based colors with collision resolution. Colors repeat beyond 12 linked roots.
- When **Commit → Changes** is grouped by repository, worktree colors and order match the branch popup. The current branch appears in a rounded label with muted text that adapts to the theme and row selection. The plugin keeps the current grouping settings and the positions of unrelated repositories.
- A same-name worktree such as `a714/demo` uses its parent name. Dated labels like `PM-20261215-shipping` shorten to `shipping`. Duplicate labels regain the date, original name and parent directories as needed. Real paths and branch names stay unchanged.
- The Git Log root column, Worktree and Paths → Roots use the same short names and colors. The file tree and commit details on the right use matching colors. The expanded column fits a single selected worktree’s name or the longest name when multiple roots are visible. Both modes split the available padding evenly between the two sides, keeping all rows left-aligned. Branch popup rows, Recent, Local and Remote group titles and the Git Log branch sidebar also use short names. Other views that read IDEA's root names may show them too.

## Open a worktree

When several worktrees of the same repository are mapped, the Git button in the main toolbar shows the branch of the worktree containing the project directory. Opening a file from another worktree, closing every editor or changing the Git Log filter keeps that selection. Opening a linked worktree in its own window shows its own branch.

The branches popup defaults to the worktree shown in the toolbar. You can still expand another worktree to act on it. Git Log and file menus keep their own targets. Independent repositories and submodules follow the usual IDEA selection rules.

The worktree submenu in the Git branches popup matches the parent menu height within the available screen area. It opens Recent and Local by default. All worktree submenus in the same project share the last expanded or collapsed state of Recent, Local and Remote. Only these display preferences are saved.

In the Git branches popup, expand a different mapped worktree and choose **Open Worktree** at the top of its submenu. The plugin matches the full path and delegates to the native Worktrees action. The current root, unrelated repositories and unresolved targets have no shortcut. Opening the primary root from a linked project requires an existing primary mapping.

The native UI integrations depend on IDEA 263 internals and may require adjustments after an upgrade. They use existing repository data without polling or running Git commands in the menu.
