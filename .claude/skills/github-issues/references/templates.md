# Issue templates
 
Ticket titles are plain, with no ID prefix. The IAMTR ID is the GitHub issue number (`#341` →
`IAMTR-341`; see `ia-monitor-conventions`). Pick the template by ticket type:
 
| Ticket types | Template |
|---|---|
| feature, story, improvement | Feature |
| bug, hotfix | Bug (a hotfix also fills in Production impact) |
| security | Security |
| refactor, tech-debt, performance | Refactor |
| task, subtask, docs, test, infrastructure, devops, maintenance | Chore / Task |
| spike | Spike |
| epic | Epic |
 
Every template keeps the same headings so `/ticket` can read them. **Every template ends its
work section with `## Plan`**, the plan for handling the ticket (see below). Fill in what's known; write
`Unknown` rather than inventing details. Acceptance criteria are numbered `AC1`, `AC2`, … and each
one must be testable.
 
Roles in iA Monitor: **Platform Admin**, **PIO engineer** (Viewer or Operator, with or without the
server settings right), **Client admin**, **Client user**, **Collector**.
 
## The Plan section (every ticket)
 
`## Plan` says **how** the ticket will be handled. `/ticket` uses it as its starting plan, and
`spring-boot-engineer` builds from the approved version.
 
```markdown
## Plan
1. <step>
2. <step>
3. <step>
 
- **Branch:** feat/IAMTR-<issue number>-<short-description> (for example feat/IAMTR-341-add-export-alert-rules)
- **Areas:** controller/AlertRuleController, service/impl/AlertRuleServiceImpl, entity/…, dto/…
- **Database:** Liquibase changeset NNNN (table, columns, RLS policy), or "none"
- **API:** endpoints added or changed, with status codes, or "none"
- **Messages:** new message keys, or "none"
- **Tests:** what proves each acceptance criterion (AC1 → …)
- **Security:** scope check, rights, anything for the security reviewer to look at
- **Risks / open questions:** …
```
 
Rules:
- **A ticket in Backlog may have `## Plan` with just `TBD`.** A ticket moves to **Ready** only when
  it has acceptance criteria **and** a real plan.
- **Spike:** the plan is the investigation approach. **Epic:** the plan is the order of its child
  tickets.
- **The plan must agree with the acceptance criteria.** Every AC has at least one test listed.
- **Changing the plan later** follows `update.md` (Plan section): only that section changes, and the
  user confirms it.
- The plan is part of the issue, so the "Never put in an issue" rules apply: no credentials, no
  client data.
 
## Feature (`type:feature`, `type:story`, `type:improvement`)
 
```markdown
## Summary
One or two sentences: what the feature does and why.
 
## User story
As a <role>, I want <capability>, so that <benefit>.
 
## Roles and rights
- Who can use it: <roles>
- Who must NOT: <roles>   (e.g. Platform Admin sees no monitoring data; client users never change settings)
- Per-server right needed: none | Viewer | Operator | server settings right
 
## Acceptance criteria
- [ ] AC1: …
- [ ] AC2: …
- [ ] AC3: A user without access to the server gets 404; a user with access but without the right gets 403.
 
## Tenant and server impact
Which client or server data it reads or changes, and how scope applies.
 
## Impact
- API: new or changed endpoints (and Collector API version, if the collector is involved)
- Database: new tables or columns (Liquibase)
- UI: screens affected
- Collector (RPGLE): changes needed, if any
 
## Out of scope
What this issue does not cover.
 
## Open questions
Anything that needs a decision (link to the README open items if relevant).
 
## Plan
TBD
```
 
## Bug (`type:bug`, `type:hotfix`)
 
```markdown
## Summary
What is wrong, in one sentence.
 
## Steps to reproduce
1. Signed in as <role> (assigned to server <id> | not assigned)
2. …
3. …
 
## Expected
What should happen.
 
## Actual
What happens instead. Include the HTTP status and `errorCode` if there is one.
 
## Evidence
Request ID(s) from the logs, and only the relevant log lines, cleaned of any credentials and client data.
 
## Environment
Hub version or commit, environment (local / test / production), collector version if involved.
 
## Affected roles and scope
Who is affected; whether data from another client or server could be seen or changed (if yes, use type:security).
 
## Acceptance criteria
- [ ] AC1: A test reproduces the bug and passes after the fix.
- [ ] AC2: …
 
## Production impact (hotfix only)
Which clients or servers are affected, since when, and the workaround if any.
 
## Priority
P0–P4, and why.
 
## Plan
TBD
```
 
## Security (`type:security`)
 
Only in a **private** repository. In a public one, use a private security advisory instead.
 
```markdown
## Summary
The weakness, described without a working exploit.
 
## Boundary
tenant | server | role | collector | outbound | exposure | credentials
 
## Preconditions
Who could exploit it and what they need (e.g. signed-in engineer assigned to one server).
 
## Impact
What could be seen or done.
 
## Acceptance criteria
- [ ] AC1: A regression test fails before the fix and passes after.
- [ ] AC2: The security-reviewer agent finds no remaining Critical or High issue in this area.
 
## Priority
P0–P4. Cross-client exposure is always P0. Severity on the spring-security-review scale.
 
## Plan
TBD
```
 
## Refactor (`type:refactor`, `type:tech-debt`, `type:performance`)
 
```markdown
## Summary
What changes in the code and why.
 
## Must not change
Behaviour, API responses, database schema (unless stated).
 
## Acceptance criteria
- [ ] AC1: All existing tests pass unchanged.
- [ ] AC2: …
 
## Risk
What could break, and how tests cover it.
 
## Plan
TBD
```
 
## Chore / Task (`type:task`, `type:subtask`, `type:docs`, `type:test`, `type:infrastructure`, `type:devops`, `type:maintenance`)
 
```markdown
## Summary
What the work is. A subtask starts with: Parent: IAMTR-<issue number> (#<issue number>).
 
## Details
Versions from → to, files affected, and any new environment variables (names only, never values).
 
## Acceptance criteria
- [ ] AC1: `./mvnw clean verify` passes.
- [ ] AC2: …
 
## Plan
TBD
```
 
## Spike (`type:spike`)
 
```markdown
## Question
What we need to find out, and the decision it feeds.
 
## Timebox
How long to spend before reporting back.
 
## Acceptance criteria
- [ ] AC1: A written conclusion (comment or doc) with a recommendation.
- [ ] AC2: Follow-up tickets created for the chosen option.
 
## Plan
TBD
```
 
## Epic (`type:epic`)
 
```markdown
## Goal
The outcome this initiative delivers.
 
## Child tickets
- [ ] IAMTR-<issue number> (#<issue number>) …
- [ ] IAMTR-<issue number> (#<issue number>) …
 
## Done when
All child tickets are Done or Cancelled, and the goal is met.
 
## Plan
TBD
```
 