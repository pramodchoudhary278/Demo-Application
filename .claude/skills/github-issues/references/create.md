# Create an issue

## Steps

1. **Collect the type, title and content.** Use what the user said and the conversation. If the
   type is unclear, ask (Feature, Bug, Security, Refactor, Chore). If it's a security issue, check
   the repository visibility first (see the skill's "Never put in an issue").
2. **Check for duplicates** before creating:

   ```bash
   gh issue list --state all --search "<key words> in:title,body" --limit 10 \
     --json number,title,state,url
   ```

   If something similar exists, show it and ask whether to create a new issue anyway, comment on
   the existing one, or stop.
3. **Fill the template** for the type from `templates.md`. Write `Unknown` for gaps; never invent
   steps, versions or criteria.
4. **Check labels:** `gh label list --limit 100`. Pick one type label, an area label and, if given,
   a priority (`priority:P0`–`P4`). Add `status:backlog`, the status for new tickets in
   `ia-monitor-conventions`. Use `status:ready` only if the user says it's ready and the acceptance
   criteria and `## Plan` are written. Add the issue to the board with the matching Status.
5. **Scan the draft** for anything from the "Never put in an issue" list, and remove it.
6. **Show the user the full draft:** title, labels, assignee, milestone and body. Ask: create / change
   / cancel.
7. **Create it** after a yes:

   ```bash
   gh issue create \
     --title "Engineer can read snapshots of an unassigned server" \
     --label "type:bug,area:hub-backend,priority:P1,status:backlog" \
     --body-file - <<'EOF'
   ## Summary
   ...
   EOF
   ```

   Optional: `--assignee "@me"`, `--milestone "V1"`, `--repo owner/name`.
8. **Show the result:** `gh issue create` prints the URL. Then suggest the next step: assign it, or
   start it with `/ticket <n>`.

## Title rules

- Imperative for features and chores ("Add alert rule copy from template"), a plain statement of the
  fault for bugs ("Alert rule update returns 500 on stale version").
- No prefixes like `[BUG]` (the label carries the type). No client names. 80 characters at most.
