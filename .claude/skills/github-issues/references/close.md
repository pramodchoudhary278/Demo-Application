# Close or reopen an issue

Closing is a change, so confirm first: show the issue, the reason, and the closing comment.

## When to close by hand

- **Work merged through a pull request:** not at merge. PRs say `Refs #123` (never `Closes`), so the
  issue stays open through **In Testing**. Close it when the ticket moves to **Done** (validated and
  accepted). Move the board Status to Done, set `status:done` and close, all together, and
  reference the PR in the closing comment. If an issue was closed early by a `Closes` keyword,
  reopen it and tell the user.
- **Not planned, duplicate, cannot reproduce, works as designed:** close by hand, with a reason and a
  comment.

## Commands

GitHub has two close reasons: `completed` (the default) and `not planned`. Post the comment first
(stdin keeps the text exact), then close:

```bash
# Completed (PR merged without the keyword)
gh issue comment 123 --body-file - <<'EOF'
Resolved by #456 (merged). All acceptance criteria are covered by tests.
EOF
gh issue close 123 --reason completed

# Duplicate
gh issue comment 123 --body-file - <<'EOF'
Duplicate of #98, which has the full description. Continuing there.
EOF
gh issue close 123 --reason "not planned"

# Cannot reproduce
gh issue comment 123 --body-file - <<'EOF'
Could not reproduce on commit abc1234 with the steps given (engineer assigned to the server, alert rule
update with a current version returns 200). Please reopen with a request ID if it happens again.
EOF
gh issue close 123 --reason "not planned"

# Reopen
gh issue reopen 123
gh issue comment 123 --body-file - <<'EOF'
Reopening: the fix in #456 does not cover client admins.
EOF
```

- **Always give a reason in the comment:** what fixed it (a PR or commit), or why it won't be done.
- **Before closing a `type:security` issue,** confirm that the fix is merged and the regression test
  exists.
- **Before closing any issue with unchecked acceptance criteria,** ask whether they're done, moved
  to another issue (link it), or dropped.
- Remove `status:` labels when closing; keep the `type:` and `area:` labels for history.

## After closing

`gh issue view 123 --json number,title,state,stateReason,url`: confirm it's closed, with the reason.
