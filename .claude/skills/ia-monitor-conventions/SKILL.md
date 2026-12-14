---
name: ia-monitor-conventions
description: >
  Use whenever creating or naming an IA-Monitor ticket, branch, commit or pull request, or moving a
  ticket's status: IAMTR ticket IDs, ticket types and labels, P0–P4 priorities, the status workflow
  on the GitHub Projects board, branch names, commit messages, PR titles and bodies, and merging.
  Applies to every IA-Monitor repository.
---

# IA-Monitor Git and Ticket Standards

One standard for **every** IA-Monitor repository (backend, frontend, collector, database, DevOps,
docs). Source: "IA-Monitor: Git Branch Naming Convention & Ticket Management Standards".

## Configuration (fill in once, then keep)

```
GITHUB_OWNER   = <login of the "Programmers.io" organisation>   # not the display name; logins have no dots
PROJECT_NUMBER = <IA-Monitor GitHub Projects board number>
```

If either value is still a placeholder:
1. Find it:
   - owner: `gh repo view --json owner --jq .owner.login`
   - board: `gh project list --owner <owner>`
2. Show the user what you found and ask them to confirm.
3. Suggest they update this file so nobody has to look it up again.

Never guess.

## Quick reference

| Thing | Format | Example |
|---|---|---|
| Ticket ID | `IAMTR-` + the GitHub issue number, no padding | issue `#341` → `IAMTR-341`, issue `#1` → `IAMTR-1` |
| Ticket (issue) title | plain title, no ID prefix (GitHub shows `#341` after it) | `Add export for alert rules` |
| Branch | `<branch-type>/IAMTR-<issue number>-<short-description>` | `feat/IAMTR-341-add-export-alert-rules` |
| Commit message | plain, lowercase, imperative description | `add monitoring api endpoint` |
| PR title | `IAMTR-<issue number>: lowercase description` | `IAMTR-341: add export for alert rules` |
| Type label | exactly one `type:…` | `type:feature` |
| Priority label | exactly one `priority:P0` … `priority:P4` | `priority:P2` |
| Status | the board's Status field, mirrored by one `status:…` label | `In Progress` / `status:in-progress` |

## Ticket IDs

- **The ID is the GitHub issue number:** the `#341` that GitHub shows after the issue title.
  The IAMTR ID is `IAMTR-` followed by that number: issue `#341` → `IAMTR-341`.
- **No padding, no leading zeros:** issue `#1` → `IAMTR-1`, `#42` → `IAMTR-42`, `#341` → `IAMTR-341`.
- **GitHub assigns the number** when the issue is created. Never pick, invent or reserve an ID
  yourself, and don't put it in the issue title.
- Read it with `gh issue view <n> --json number,title,url` and use `.number`.

**Find a ticket by its ID:** `IAMTR-341` is issue `341`:

```bash
gh issue view 341 --json number,title,state,url
# other repository:
gh issue view 341 --repo <owner/repo> --json number,title,state,url
```

## Ticket types

Every ticket has **exactly one** type label:

| Ticket type | Label | Use for |
|---|---|---|
| Epic | `type:epic` | Large initiative grouping many tickets. Never gets a branch |
| Feature | `type:feature` | New user-facing or system functionality |
| User Story | `type:story` | A requirement from a user's point of view |
| Task | `type:task` | General development or operational work |
| Subtask | `type:subtask` | Part of another ticket. It has its own issue number (so its own IAMTR ID), and its body links the parent |
| Bug | `type:bug` | Defect in existing functionality |
| Hotfix | `type:hotfix` | Urgent production defect (normally P0 or P1) |
| Improvement | `type:improvement` | Enhancement to existing functionality |
| Refactor | `type:refactor` | Internal restructuring, no behaviour change |
| Technical Debt | `type:tech-debt` | Maintainability work |
| Research / Spike | `type:spike` | Investigation; the result is a written conclusion, not necessarily code |
| Documentation | `type:docs` | Creating or updating documentation |
| Testing | `type:test` | Test and QA work |
| Security | `type:security` | Security development or fixes |
| Performance | `type:performance` | Performance optimization |
| Infrastructure | `type:infrastructure` | Infrastructure provisioning or configuration |
| DevOps / CI/CD | `type:devops` | Build and deployment automation |
| Maintenance | `type:maintenance` | Dependency upgrades and routine upkeep |

Area labels from the `github-issues` skill (`area:hub-backend`, `area:collector-ibmi`, …) may be
added alongside.

## Priorities

Every ticket has **exactly one** priority label:

| Label | Level | Meaning |
|---|---|---|
| `priority:P0` | Critical | Production outage or severe security incident |
| `priority:P1` | High | Major functionality broken |
| `priority:P2` | Medium | Important issue, manageable impact |
| `priority:P3` | Low | Minor improvement or noncritical issue |
| `priority:P4` | Backlog | Optional enhancement or future work |

A `type:hotfix` ticket is P0 or P1. A security issue that exposes one client's data to another is
always P0.

## Status workflow

The **GitHub Projects board's Status field is the source of truth.** The matching `status:` label
mirrors it so `gh issue list --label` can filter. **Always change both together**, and remove the
old status label.

| Board status | Label | Moves here when |
|---|---|---|
| Backlog | `status:backlog` | The ticket is created |
| Ready | `status:ready` | Acceptance criteria **and** the `## Plan` section are written, and it's prioritised |
| In Progress | `status:in-progress` | The branch is created and work starts |
| In Review | `status:in-review` | A pull request is opened |
| In Testing | `status:in-testing` | The PR is merged and the change is being validated in the test environment |
| Done | `status:done` | Validated and accepted; **the issue is closed now** |
| Cancelled | `status:cancelled` | Work won't proceed; the issue is closed as not planned |

- **PRs say `Refs #<n>`, not `Closes #<n>`.** "Closes" would close the issue at merge, which skips
  In Testing. The issue is closed when it moves to Done (see the `github-issues` skill, close).
- **An epic** is Done when all its child tickets are Done or Cancelled.

### Board commands

These need the `project` scope on the user's `gh` login. If a command says the scope is missing,
tell the user to run `gh auth refresh -s project` themselves.

```bash
# Add an issue to the board (once, at creation)
gh project item-add <PROJECT_NUMBER> --owner <GITHUB_OWNER> --url <issue-url>

# IDs needed to set the Status field
gh project view <PROJECT_NUMBER> --owner <GITHUB_OWNER> --format json --jq .id          # project ID
gh project field-list <PROJECT_NUMBER> --owner <GITHUB_OWNER> --format json \
  --jq '.fields[] | select(.name=="Status") | {id, options}'                              # field ID + option IDs
gh project item-list <PROJECT_NUMBER> --owner <GITHUB_OWNER> --format json --limit 500 \
  --jq '.items[] | select(.content.url=="<issue-url>") | .id'                            # item ID

# Set the status, and mirror the label in the same step
gh project item-edit --id <item-id> --project-id <project-id> \
  --field-id <status-field-id> --single-select-option-id <option-id-for-In-Progress>
gh issue edit <n> --repo <repo> --remove-label "status:ready" --add-label "status:in-progress"
```

Status changes are changes: confirm them with the user, like any other issue change.

## Branches

**Format:** `<branch-type>/IAMTR-<issue number>-<short-description>`, where the number is the GitHub
issue number with no padding (`feat/IAMTR-1-…`, `feat/IAMTR-341-…`).

| Branch type | Use for |
|---|---|
| `feat/` | New functionality |
| `fix/` | Fixing a defect |
| `hotfix/` | Critical production fix |
| `refactor/` | Code structure |
| `chore/` | Routine maintenance |
| `docs/` | Documentation |
| `test/` | Adding or improving tests |
| `perf/` | Performance |
| `ci/` | Pipelines and automation |
| `build/` | Build configuration |
| `infra/` | Infrastructure |
| `security/` | Security improvements |
| `revert/` | Reverting earlier changes |

**Default branch type for each ticket type.** Ticket and branch types don't have to match one to
one; this is the starting suggestion, and the user can choose another:

| Ticket type | Branch type |
|---|---|
| feature, story, improvement, subtask (of a feature) | `feat/` |
| bug | `fix/` |
| hotfix | `hotfix/` |
| refactor, tech-debt | `refactor/` |
| security | `security/` |
| performance | `perf/` |
| docs | `docs/` |
| test | `test/` |
| devops | `ci/` (or `build/` for build files only) |
| infrastructure | `infra/` |
| maintenance | `chore/` |
| task | the type of work it actually is; ask if unclear |
| spike | `chore/`, only if code is committed at all |
| epic | none: epics are delivered through their child tickets |

**Rules:**
1. Everything lowercase, **except `IAMTR`**, which stays uppercase.
2. The description uses lowercase letters, digits and hyphens: no spaces, underscores or other
   characters. Aim for 3–6 words, and stay under 60 characters for the whole name.
3. One branch, one primary ticket.
4. **Check the name before creating the branch:**

   ```
   ^(feat|fix|hotfix|refactor|chore|docs|test|perf|ci|build|infra|security|revert)/IAMTR-[1-9][0-9]*-[a-z0-9]+(-[a-z0-9]+)*$
   ```

5. **To build the description from the title,** lowercase it, turn everything that isn't a letter
   or digit into a hyphen, merge repeated hyphens, drop filler words (a, an, the, for, of, to), and
   keep the 3–6 most meaningful words.
   Issue `#341` "Add export for alert rules" → `feat/IAMTR-341-add-export-alert-rules`;
   issue `#1` "Add monitoring API" → `feat/IAMTR-1-add-monitoring-api`.
6. **Branch from the base branch the user chooses,** brought up to date
   (`git fetch origin && git switch <base> && git pull --ff-only`). Never assume `main` or the
   default branch. The main session asks the user. A subagent that wasn't given a base branch stops
   and asks for it in its report. The PR targets the same base branch.
7. **Delete the branch after it's merged**, both remote and local. `gh pr merge … --delete-branch`
   does both.

## Commits

**Format:** a plain description, lowercase, imperative ("add", not "added" or "adds"):

```
add monitoring api endpoint
```

- No type prefix and no ticket ID in the commit message: the branch and the PR carry them.
- At most 72 characters on the first line, no full stop at the end.
- An optional body after a blank line explains **why**, not what.
- One logical change per commit. Never commit `.env`, keys or generated files.

**Merging:** use **squash merge**, so `main` gets one commit per PR whose message is the PR title
(`IAMTR-341: add export for alert rules`). This keeps every ticket traceable in `main`'s history, even though
individual commits don't name the ticket.

## Pull requests

**Title:** `IAMTR-<issue number>: lowercase description`, for example
`IAMTR-341: add export for alert rules`. The
description matches the branch's meaning, in words instead of hyphens.

**Body:**

```markdown
## Ticket
IAMTR-341 – Refs #341          <!-- or Refs owner/repo#341 when the issue is in another repository -->

## Summary
What changed and why, in 2–4 sentences.

## Changes
- …

## Acceptance criteria
- [x] AC1 – covered by `AlertRuleControllerIT.engineerCannotReadUnassignedServer`
- [ ] AC2 – …

## Testing
`./mvnw clean verify`: N tests, 0 failures (unit and integration).

## Security review
Findings by severity and how each was handled, or "No findings".

## Notes for reviewers
Decisions to check, follow-ups, required environment variables (names only).
```

- **Use `Refs`, never `Closes` or `Fixes`** (see Status workflow).
- **Create the PR as a draft** if anything is still open.
- **Creating, merging or closing a PR needs the user's yes.** Merge with
  `gh pr merge <n> --squash --delete-branch`.

## Gotchas

- Agent writes `feature/`, `bugfix/` or `Feat/` → use the branch types above, lowercase.
- Agent writes `iamtr-341`, `IAMTR-001` or `IAMTR-01` → uppercase `IAMTR`, no padding: `IAMTR-341`, `IAMTR-1`.
- Agent invents an ID or computes a "next free" one → the ID is the issue number GitHub assigned.
- Agent puts `IAMTR-XXX:` in the issue title → the title stays plain; GitHub shows the number.
- Agent writes `feat: add …` or `IAMTR-341 add …` as a commit message → a plain description.
- Agent writes the PR title in Conventional Commit style → `IAMTR-<issue number>: description`.
- Agent puts `Closes #n` in a PR → `Refs #n`; the issue closes at Done.
- Agent adds a second type or priority label → exactly one of each.
- Agent changes the board status but not the label, or the reverse → both together.
- Agent guesses the board number or organisation login → look it up and confirm.
- Agent creates a branch for an epic → epics have none; branch the child ticket.
