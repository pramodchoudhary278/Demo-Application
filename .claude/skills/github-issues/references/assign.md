# Assign issues

Assigning is a change, so confirm first: "Assign #123 to alice (and remove bob)?"

```bash
gh issue edit 123 --add-assignee "@me"                          # yourself
gh issue edit 123 --add-assignee "alice"                        # someone else
gh issue edit 123 --add-assignee "alice,bob"                    # several, comma-separated, no spaces
gh issue edit 123 --remove-assignee "bob"                       # remove one
gh issue edit 123 --remove-assignee "bob" --add-assignee "alice"   # hand over
```

- **Use `@me` for yourself.** You don't need to know your username.
- **Assignees need access to the repository.** If `gh` rejects a name, say so; don't guess
  alternatives.
- **Removing everyone:** list the current assignees
  (`gh issue view 123 --json assignees`) and remove them by name.
- **Assigning someone else:** offer to add a short comment saying why. Don't add one, or an
  `@mention`, unless the user says yes.
- **Taking an issue to work on:** combine with the status label (see `update.md`, Start work).

## Who has what

```bash
gh issue list --assignee "@me" --state open
gh issue list --assignee "alice" --state open
gh issue list --search "no:assignee is:open"
```

When asked to spread work, show each person's open count first (one `gh issue list --assignee <user>
--json number --jq length` per person), and propose assignments for the user to confirm. Don't
assign in bulk without that.
