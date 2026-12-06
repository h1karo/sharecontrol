# Developer tools

## Check commit messages

Use Node.js 24 with npm. From the worktree root, install the locked tools once with `npm ci --ignore-scripts`. Repeat after the lockfile changes.

| To check | Run |
| --- | --- |
| A proposed subject | `echo 'fix(paper): preserve the block mark' \| npm run commitlint` |
| The complete message in a text file | `npm run commitlint -- --edit message.txt` |
| The latest commit | `npm run commitlint -- --last` |
| Your branch before opening a PR | `npm run commitlint -- --from origin/release --to HEAD` |

Fetch `origin/release` first for the branch check. CI checks the PR's commit range and the commits added by a push to `release`. Commitlint exempts standard Git and GitHub merge headers and the short form `Merge release into feat/topic`. It matches the subject line. Use a Conventional Commit subject for a custom merge message outside those forms. A failed check names the rule and shows the offending message.

Commitlint checks message structure and line lengths. Reviewers judge whether the subject is imperative, the type fits the diff, and the commit covers one change. [Commit conventions](commits.md)
