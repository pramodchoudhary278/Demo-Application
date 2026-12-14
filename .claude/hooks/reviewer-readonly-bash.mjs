// security-reviewer: Bash may only read. Every simple command in the call must be on the read-only
// list below; anything else (writes, Git state changes, network, command substitution) is blocked.
import { readInput, block, allow, segments } from './lib.mjs';

const input = await readInput();
const command = String(input?.tool_input?.command ?? '');

if (/\$\(|`|<\(|>\(/.test(command)) {
  block('the security reviewer is read-only: command substitution is not allowed.');
}

// Any output redirection other than discarding to /dev/null or merging stderr is a write.
const withoutSafeRedirects = command
  .replace(/\d?>\s*\/dev\/null/g, '')
  .replace(/\d?>&\d/g, '');
if (/>/.test(withoutSafeRedirects)) {
  block('the security reviewer is read-only: output redirection (>) writes files.');
}

const READ_ONLY = [
  /^git (diff|log|show|status|ls-files|blame|grep|merge-base|rev-parse)\b/,
  /^git branch (--show-current|-r|-a|--list)\b/,
  /^(grep|rg|ls|cat|head|tail|wc|cut|nl|stat|pwd|echo|uniq|basename|dirname)\b/,
  /^sed -n\b/,
  /^find\b/,
  /^\.\/mvnw (-q )?test\b/,
  /^\.?[\\/]?mvnw\.cmd (-q )?test\b/,
];

for (const seg of segments(command)) {
  if (!READ_ONLY.some((re) => re.test(seg))) {
    block(`the security reviewer is read-only, and "${seg}" is not on its read-only command list `
      + '(git diff/log/show/status/ls-files/blame/grep, grep, rg, ls, cat, head, tail, wc, sed -n, find, ./mvnw test).');
  }
  if (/^find\b/.test(seg) && /\s-(exec|execdir|ok|okdir|delete|fprint|fprintf|fls)\b/.test(seg)) {
    block('the security reviewer is read-only: find with -exec or -delete is not allowed.');
  }
  if (/^sed\b/.test(seg) && /\s-i\b|\s--in-place\b/.test(seg)) {
    block('the security reviewer is read-only: sed -i edits files.');
  }
  if (/^git grep\b/.test(seg) && /\s-O\b|--open-files-in-pager/.test(seg)) {
    block('the security reviewer is read-only: git grep -O runs a program.');
  }
}

allow();
