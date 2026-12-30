<p align="center">
  <img src="assets/logo.svg" width="88" alt="Git Prism">
</p>

<h1 align="center">Git Prism</h1>

<p align="center">
  Find deleted code, trace commits and review changes across worktrees in IntelliJ IDEA.
</p>

<p align="center">
  <strong>English</strong> · <a href="README.zh.md">简体中文</a> ·
  <a href="https://github.com/ZhangNima66/intellij-git-prism/releases/latest">Download</a> ·
  <a href="docs/usage.md">User guide</a> · <a href="CHANGELOG.md">Changelog</a>
</p>

## Who deleted this code?

Orders over a certain amount used to ship for free. Where did that rule go? Right-click a line number, choose **Annotate with Git Blame (Include Deleted Lines)** and click `−3` to expand the three missing lines in place.

![The deleted free shipping condition with Sam’s deletion in blue and Alex’s earlier edits in red](assets/screenshots/deleted-lines.png)

The **blue annotation** points to the commit where Sam removed the rule. The **red annotations** show Alex’s last edit to each line before deletion. Click an annotation to open Git Log or right-click to see the diff. The read-only preview keeps the file and its line numbers intact.

Git Prism shows pure deletions and stops at renames. If it cannot place a block reliably, look in **Deleted Lines History…**. [History limits and shortcuts](docs/usage.md#inspect-deleted-lines)

## Install and update

1. Download `git-prism-<version>-signed.zip` from [GitHub Releases](https://github.com/ZhangNima66/intellij-git-prism/releases/latest). Keep it zipped. If you have Worktree Lens installed, disable it first. [Migration guide](docs/usage.md#migrating-from-worktree-lens)
2. In IDEA, open **Settings → Plugins → ⚙ → Install Plugin from Disk…** and select the signed ZIP. The certificate is self-signed. If IDEA prompts you to trust it, check the SHA-256 on the release page first.
3. Restart if prompted. Expand **Settings → Tools → Git Prism** for **AI Commit** and **Git 提示** (Git hints). To update from GitHub, install the new ZIP the same way.

This release targets **IntelliJ IDEA 2026.3.1** (minimum build `263.8311.190`) with Git and the bundled Git plugin. Some views use internal IDEA APIs. Other builds have not been verified.

## See who last changed a line

Move the caret to see the author, date and commit subject at the end of the line. Local edits show `You • Uncommitted changes`. You can turn inline blame off under **Git 提示**.

<img src="assets/screenshots/inline-blame.png" width="720" alt="Inline blame showing Alex, the date and the original shipping commit">

## Spot merged branches

In the branches popup and Git Log sidebar, a gray merge icon means the base already contains the local branch tip. Look for the icon beside `done` below.

<img src="assets/screenshots/merged-branches.png" width="375" alt="Merge indicator beside the local branch named done">

By default, Git Prism checks the local snapshot of `origin/master`, then local `master`. It never fetches or switches to `main` automatically. In **Git 提示**, you can choose `main` or a custom branch, turn off remote preference, or [override the defaults for one project](docs/usage.md#inline-blame-and-merged-branches). Squash merges and cherry-picks can leave a branch unmarked.

## Review a branch from its merge base

Select two branches in **Git → Log → Branches**, right-click and choose **Show Diff from Merge Base → Review** for the branch you want to inspect. Open individual diffs in IDEA’s native file tree. To review the current branch, select the base in the toolbar’s branch popup instead. [Comparison direction and merge example](docs/usage.md#review-from-the-merge-base)

## Review multiple worktrees in one window

Git Prism syncs linked worktrees reported by Git into IDEA’s **VCS Directory Mappings**. Group **Commit → Changes** by repository to see each worktree’s color, short name and branch. Open a file to review its diff.

In **Commit → Worktree**, check one or more worktrees or hold ⌘ (Ctrl on Windows and Linux) and click to isolate one. This filters **Changes** and **Unversioned Files** together. Click **×** to show all roots. [Commit filter and selection](docs/usage.md#commit-worktree-filter)

<img src="assets/commit-window.png" width="490" alt="Changes grouped by four worktrees with branch labels">

Choose **Worktrees** from the **Project** window’s view menu to browse files in another worktree. Double-click a file to edit it in this window without importing another project. [Browse worktree files](docs/usage.md#browse-worktree-files)

Use **Git → Log → Worktree** to select one or more roots. The selection stays in sync with **Paths → Roots** and preserves the branch filter. Git Prism does not create, delete or switch worktrees. [Worktree guide](docs/usage.md#review-worktrees)

## Draft a commit message with AI (optional)

Set up a model and API key under **AI Commit**. Check changes in IDEA’s **Commit** window and click the sparkle button to draft an editable message. Right-click to switch profiles. Generation requires a selection. You decide when to commit or push.

<img src="assets/screenshots/ai-commit.png" width="740" alt="AI Commit settings under Git Prism with profile, model, protocol and language controls">

**Review your selection before sending.** Generation sends a prompt, relative paths and checked text changes, including new files, to your configured provider. Binary files are skipped. Diffs over 100,000 characters require confirmation. IDEA Password Safe stores API keys. Testing a connection sends a fixed short prompt. All other features work without AI.

---

[User guide](docs/usage.md) · [Development](docs/development.md) · [Local signing and updates](docs/local-publishing.md#local-signing-and-updates) · [MIT license](LICENSE)

[ZhangNima66](https://github.com/ZhangNima66) maintains Git Prism independently. It builds on [Worktree Lens](https://github.com/shixianqin/intellij-worktree-lens) by shixianqin and retains the original copyright notice.
