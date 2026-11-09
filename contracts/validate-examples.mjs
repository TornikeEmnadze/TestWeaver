import { readFileSync } from 'node:fs';
import { validateScenario } from './validate.mjs';

for (const [name, expected] of [['valid-foundation', true], ['invalid-unresolved-variable', false]]) {
  const result = validateScenario(JSON.parse(readFileSync(new URL(`./examples/${name}.json`, import.meta.url))));
  console.log(`${name}: ${result.valid ? 'valid' : 'invalid'} (expected ${expected ? 'valid' : 'invalid'})`);
  if (result.valid !== expected) { console.error(result.errors); process.exitCode = 1; }
}
