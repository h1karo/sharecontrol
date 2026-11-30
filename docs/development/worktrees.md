# Worktrees and private files

Keep the main checkout on `release`. Before starting a task and after merging its PR, update the main checkout with `git pull --ff-only`. Create a topic branch from the updated `release`, commit in its linked worktree and push the topic branch. Open a pull request targeting `release` and merge it on GitHub after the `build` check passes. Direct commits, cherry-picks and pushes to `release` bypass this workflow. If Git reports divergence, inspect the local and remote histories before updating the main checkout. [Version control rules](../../.ai/rules/61-vcs.md)

The main checkout stores private files in its ignored `.local/` directory. An optional `post-checkout` hook links `.local` in linked worktrees to that directory. Edits to shared files are visible from each checkout. Keep worktrees outside the shared directory so the link does not lead back into the worktree. A fresh clone or CI checkout builds without `.local/` or the hook. Separate clones have separate private files.

## Write the pull request

Before opening a PR, read the full diff from the merge base with the actual target branch to the proposed head (`git diff <target>...HEAD`). Use that diff to write both the title and description. When review changes the scope, update both before merging.

Write the title as one English phrase answering “What will merging this PR change?” Start with a capitalized imperative verb, name the concrete outcome, and omit the commit prefix and final period. Reuse a commit subject only when it independently meets these rules and covers the whole diff. For example, a branch adding Kotlin analysis and coverage reporting could be titled `Add Kotlin quality checks and test coverage to CI`.

Use the [PR template](../../.github/PULL_REQUEST_TEMPLATE.md) for every description, including PRs opened from the command line. Fill in these three sections in English, in order.

- **Summary** — Explain the overall outcome, who it affects and why it matters in one or two sentences.
- **Changes** — List the material changes in the full diff, grouped by outcome. Include any compatibility impact or migration steps here.
- **Verification** — Give the commands or manual checks performed and their observed results. Identify relevant checks still pending or skipped and explain why. If no checks ran, say so and give the reason.

## Install the hook

Use Git Bash on Windows or a shell on macOS or Linux. From the main checkout at a revision you trust, run the following in Bash. Git for Windows needs a filesystem and account that can create native directory symlinks. Windows Developer Mode can provide that permission without elevation.

```bash
(
    set -e
    root=$(git rev-parse --show-toplevel)
    if git config --get-all core.hooksPath >/dev/null; then
        echo 'Keep the configured hooks path and integrate the hook there.' >&2
        exit 1
    fi
    hooks=$(git rev-parse --path-format=absolute --git-path hooks)
    hook="$hooks/post-checkout"
    if [[ -e $hook || -L $hook ]]; then
        echo 'Keep the existing post-checkout hook and integrate the script into it.' >&2
        exit 1
    fi
    mkdir -p -- "$hooks"
    (set -C; cat < "$root/scripts/hooks/post-checkout" > "$hook")
    chmod +x -- "$hook"
)
```

The installation copies the script into Git's hooks directory and preserves an existing hook. If you already use a `post-checkout` hook or a custom `core.hooksPath`, keep that setup. Save a reviewed copy of the script alongside your hooks under a distinct name and have your existing `post-checkout` call it with `"$@"`. Use a trusted absolute script path so a checkout cannot substitute its own hook code. Copy a fresh reviewed version when you want to update the installed hook.

## Create or repair a linked worktree

Name each topic branch `<type>/<description>`. Choose the type for the work, for example `ci/release-from-tag` for a release workflow or `fix/inventory-restore` for a bug fix. Create the branch and its worktree from the updated `release` branch in the main checkout.

```bash
git worktree add -b ci/release-from-tag "../ShareControl release from tag" release
cd "../ShareControl release from tag"
ls -ld .local
```

The hook creates the main checkout's `.local/` if needed and links to it. It requires both checkouts to ignore `.local` and to have no tracked entries at that path. It leaves existing directories, files and links in place. The link step can be retried after a permission or filesystem error.

In IntelliJ IDEA with Air, start from the updated `release` checkout and select **New Local Worktree** with a topic branch. Push the topic branch from the session to open its PR. Set the worktree root outside the main checkout under **Settings → AI → Air → Worktrees**.

If Air creates the worktree without running checkout hooks, open Bash in that worktree and run the installed copy explicitly. If the worktree is inside the main checkout's `.local/`, use a worktree location outside it. The same command repairs an eligible worktree created before installation.

```bash
hook=$(git rev-parse --path-format=absolute --git-path hooks/post-checkout)
bash "$hook" unused unused 1
ls -ld .local
```

If you integrated the script into an existing hook, substitute the path of your saved copy in the `bash` command.

After the PR is merged, close the linked project in the IDE and run `git worktree remove "../ShareControl release from tag"` from the main checkout. Git removes the checkout and its link. The main `.local/` directory retains the shared files. If Git reports uncommitted work, inspect the worktree before removing it.

## Disable sharing

Remove the installed `post-checkout` copy if it is the only hook at that path. For an integrated hook, remove the call and its separate script copy. Existing links continue to share files until removed. From each linked worktree, use Git Bash or a Unix shell to remove the link itself. The guard skips a physical directory.

```bash
if [ -L .local ]; then
    unlink .local
fi
```

Keep the main checkout's `.local/` directory and its contents. A linked worktree can then create its own ignored `.local/` directory as needed.
