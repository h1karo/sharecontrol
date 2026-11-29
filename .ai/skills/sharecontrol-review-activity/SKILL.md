---
name: sharecontrol-review-activity
description: Report requested GitHub pull request activity or assess review outcomes across a historical set of pull requests. Use for multi-PR analysis, not a single PR review or merge-readiness check.
---

# Report pull request activity or review outcomes

Choose activity or retrospective multi-PR effectiveness as requested. For one PR, local diff, or merge readiness, use [sharecontrol-pr-review](../sharecontrol-pr-review/SKILL.md).

## Scope and access

Resolve repositories, person, actions, PR states, and window from the request or metadata. Do not hardcode users, repositories, dates, timezones, workdays, or key formats. A named-user report may be run by another authorized user; resolve the viewer only if “my” is requested but unclear.

Pin one `as_of`. Use timezone-aware `[start, end)` bounds. “Today” is the calendar day in the known user's timezone unless a custom workday is requested. Apply exact bounds locally to event times.

Use an available authorized read-only source: GitHub integration, authenticated `gh` or API reads, public data, exports, or existing local Git. Discover schemas where applicable; request the largest pages and follow every page or cursor for each repository and PR. Reapply filters locally: `updated_at` is a candidate filter; verify action, actor, and timestamp from the event. State access, pagination, history, or revision gaps and withhold dependent conclusions. Do not write to GitHub or publish reports.

## Activity report

Confirm qualifying actions; include all states unless filtered. Retrieve relevant review, comment, or timeline events and filter by actor and time. Deduplicate by repository plus PR, retain distinct events, and sort by earliest event, repository order, then PR number. Link each PR to its action and timestamp. Extract task keys only if requested, from specified fields and pattern, deduplicating first occurrences.

## Review-effectiveness assessment

Define the sample, reviewer, filters, and cutoff. For each concern, record event/note ID, author, timestamp, body, location, and revision. Group follow-ups on one issue, split unrelated concerns, and account for every note.

Inspect the snapshot seen by the reviewer, using its associated revision or the latest PR head at or before the event; state the basis. Trace later commits to the first code fix, record its revision and code evidence, then check the merged or stated `as_of` head. A reply or resolved thread is not proof. Mark a broken event-to-snapshot-to-fix link unverified. Classify outcomes as fixed, partial, still present, or unverified; distinguish code defects from missing tests or documentation.

Base conclusions on snapshots and fixes, not note volume. Show sample, denominators, filters, and access coverage. Counts are descriptive; do not rank or infer quality, productivity, or causality from raw counts. Compare people only if explicitly requested and samples support it. Calculate timing only if requested and event boundaries, timezone, cutoff, and work calendar are known.

## Output

Separate “not observed,” “not present,” and “could not inspect.” State material limitations. Return inline unless a standalone report is requested; save it under `.local/reports/` per the [local artifact rule](../../rules/65-local-artifact-storage.md). Include exact window, timezone, repositories, filters, source, retrieval completeness, linked event → snapshot → fix evidence, results, and limitations. Keep reports local and uncommitted. Distinguish code inspected, checks run, and unverified scenarios per [testing and review](../../rules/40-testing-and-review.md).
