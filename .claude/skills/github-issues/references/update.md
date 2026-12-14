# Update an issue

Every change here needs the user's confirmation first: show the issue number and exactly what will
change.

## Title, body, milestone

```bash
gh issue edit 123 --title "Alert rule update returns 500 on stale version"
gh issue edit 123 --milestone "V1"
gh issue edit 123 --remove-milestone
```

**Body:** read the current body first (`gh issue view 123 --json body`), show the user the new
version (or a clear before/after of the changed section), then:

```bash
gh issue edit 123 --body-file - <<'EOF'
## Summary
...
EOF
```

Prefer **adding a comment** over rewriting someone else's body, unless the user owns the issue or
asks for the rewrite.

## Labels

```bash
gh issue edit 123 --add-label "type:bug,priority:P1"
gh issue edit 123 --remove-label "status:backlog" --add-label "status:ready"
```

- Keep **one** `type:`, one `priority:` and one `status:` label. When adding one, remove the old one
  in the same command.
- Use existing labels only (`gh label list`). Ask before creating one.

## Comments

```bash
gh issue comment 123 --body-file - <<'EOF'
## Status update
Implementation is on branch `fix/IAMTR-123-stale-version-conflict`. AC1 and AC2 are covered by tests; AC3 is waiting
on the decision about retention.
EOF
```

- Show the full comment text before posting.
- `@mentions` notify people, so only include them when asked.
- To fix your own last comment instead of adding another: `gh issue comment 123 --edit-last --body-file -`.

## Status patterns

Every status change moves the **board Status** and the `status:` label together
(`ia-monitor-conventions`, Status workflow). The label commands are below. Change the board field in
the same step.

| Situation | Board Status | Label command |
|---|---|---|
| Start work | In Progress | `gh issue edit 123 --add-assignee "@me" --remove-label "status:ready" --add-label "status:in-progress"` |
| Pull request open | In Review | `--remove-label "status:in-progress" --add-label "status:in-review"`; the PR body says `Refs #123`, never `Closes` |
| PR merged, being validated | In Testing | `--remove-label "status:in-review" --add-label "status:in-testing"` |
| Validated and accepted | Done | `--remove-label "status:in-testing" --add-label "status:done"`, then close (`close.md`) |
| Blocked or needs details from the author | unchanged | comment saying on what, or with the questions; the status stays as it is |

## After the change

`gh issue view 123 --json number,title,labels,assignees,milestone,url`: show what changed and give
the URL.
