---
description: Manage iA Monitor GitHub issues (create, list, view, update, assign, comment, close, triage) with the gh CLI
argument-hint: "[create|list|view|update|assign|comment|close|reopen|triage] [issue-number] [details...]"
---

# /issue: manage GitHub tickets

Load the `github-issues` skill and follow it, including reading the matching file in its
`references/` folder before running any `gh` command.

Arguments given: `$ARGUMENTS`

## 1. Work out the request

Read `$ARGUMENTS`:
- **First word = action:** `create`, `list`, `view`, `update`, `assign`, `comment`, `close`,
  `reopen`, `triage`.
- **A number = the issue.** `owner/repo#123` means another repository.
- **The rest = details:** a filter for `list`, an assignee for `assign`, a reason for `close`, a
  description for `create`.

Natural phrasing works too: `/issue my open bugs`, `/issue assign 42 to me`,
`/issue close 17 duplicate of 12`.

If the action is missing, ask with `AskUserQuestion` (single choice):
- **Create** a new ticket
- **List or search** tickets
- **View** a ticket
- **Update**: labels, title, body, milestone, comment
- **Assign or unassign**
- **Close or reopen**
- **Triage** untriaged tickets

Then ask only for what that action still needs: the issue number, the type for `create`, the
assignee for `assign`, the reason for `close`. Combine these questions into one `AskUserQuestion`
call where possible.

## 2. Check readiness (once per session)

- `gh auth status`. If it isn't signed in, stop and tell the user to run `gh auth login`
  themselves. Never ask for a token.
- `gh repo view --json nameWithOwner,visibility`, to know the repository and whether it's public.

## 3. Do it

- **Reads** (`list`, `view`): run them and present the results as the skill describes.
- **Changes** (`create`, `update`, `assign`, `comment`, `close`, `reopen`, `triage`): show the exact
  change and the full text first, get a yes, then run. One confirmation covers one action, or one
  listed batch in triage.
- **Bodies and comments** go through `--body-file -` with a quoted heredoc. No temp files.
- **Before anything is posted**, remove credentials, client data, and security details that
  shouldn't be in a public repository.

## 4. Finish

- Show the result: number, title, state, labels, assignees, URL.
- Suggest one next step that fits:
  - after `create` or `view` of a ready ticket: `/ticket <n>` to implement it;
  - after `list`: view one of them;
  - after `assign` to yourself: mark it in progress.

Don't take that next step without the user asking.
