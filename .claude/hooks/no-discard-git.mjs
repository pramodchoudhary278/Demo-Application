// spring-boot-engineer and spring-boot-tester: never throw away uncommitted work.
// Under /ticket, stages don't commit, so the ticket's own changes live only in the working tree.
import { readInput, block, allow, segments } from './lib.mjs';

const input = await readInput();
const command = String(input?.tool_input?.command ?? '');

const DISCARDS = [
  [/^git stash\b/, 'git stash'],
  [/^git reset\b.*--(hard|merge|keep)\b/, 'git reset --hard/--merge/--keep'],
  [/^git restore\b(?!.*--staged)/, 'git restore (without --staged)'],
  [/^git checkout\b.*(\s--(\s|$)|\s\.(\s|$)|\s-f\b|\s--force\b)/, 'git checkout -- <path>, ., or -f'],
  [/^git clean\b/, 'git clean'],
  [/^git switch\b.*(\s-f\b|\s--force\b|--discard-changes)/, 'git switch -f/--discard-changes'],
  [/^git rebase\b/, 'git rebase'],
  [/^git push\b/, 'git push'],
];

for (const seg of segments(command)) {
  for (const [re, name] of DISCARDS) {
    if (re.test(seg)) {
      block(`${name} can discard or publish uncommitted ticket work, which agents may not do. `
        + 'Report it under Questions or blockers instead; the orchestrator asks the user.');
    }
  }
}

allow();
