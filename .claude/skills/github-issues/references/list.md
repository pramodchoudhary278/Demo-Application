# List, search and triage issues

Reading only, so no confirmation is needed.

## Common filters

```bash
# Open issues (default), newest first
gh issue list --state open --limit 30 --json number,title,labels,assignees,updatedAt

# Mine
gh issue list --assignee "@me" --state open --limit 30

# By type, area, priority, status
gh issue list --label "type:bug" --label "priority:P1" --state open --limit 30

# Unassigned (note: --assignee "" does NOT work)
gh issue list --search "no:assignee is:open" --limit 30

# Unlabelled or needing triage
gh issue list --search "no:label is:open" --limit 30
gh issue list --label "status:backlog" --limit 30

# Text search in title and body
gh issue list --search "lockout in:title,body" --state all --limit 20

# Created by someone, or mentioning someone
gh issue list --author "username" --limit 30
gh issue list --search "mentions:username is:open" --limit 30

# A milestone
gh issue list --milestone "V1" --state open --limit 50
```

- Use `--json` with only the fields needed, and present a table: number, title, labels, assignees,
  last updated.
- Use `--limit`. The default is 30; never pull hundreds of issues into the conversation. For big
  counts, give the count (`--json number --jq length`) and the top items.
- Several `--label` flags mean **all** of those labels. For "any of", run separate queries or use
  `--search "label:type:bug,type:security"`.

## Triage a batch

1. List `status:backlog` plus `no:label is:open`.
2. For each issue, read it (`view.md`) and propose: type, area, priority (`P0`–`P4`), status
   (`status:ready` if the acceptance criteria and `## Plan` are written, otherwise it stays
   `status:backlog`), and missing information (for example, no acceptance criteria).
3. Show **all** proposals as one table and ask for confirmation, changes, or which to skip.
4. Apply the confirmed changes with `update.md`, one issue at a time, and report each result.
5. Where an issue lacks acceptance criteria, propose them as a comment for the author to confirm.
   Don't rewrite someone else's issue body without a yes.
