// spring-boot-tester: Edit and Write only under src/test/ (test code, test resources, test data).
import { readInput, block, allow } from './lib.mjs';

const input = await readInput();
const filePath = String(input?.tool_input?.file_path ?? '').replace(/[\\/]+/g, '/');

if (!filePath) {
  block('the tester may only edit files under src/test/, and this call names no file.');
}

if (/(^|\/)src\/test\//.test(filePath) && !/(^|\/)\.\.(\/|$)/.test(filePath)) {
  allow();
}

block(`the tester may only edit files under src/test/, not "${filePath}". `
  + 'If a test needs a production change, leave the test failing and report it.');
