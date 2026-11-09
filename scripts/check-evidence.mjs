import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {createHash} from 'node:crypto';
import {resolve,sep} from 'node:path';
import {validateScenario} from '../contracts/validate.mjs';

const root=resolve('evidence/library-inventory');
const read=name=>JSON.parse(readFileSync(resolve(root,name),'utf8'));
const sha256=bytes=>createHash('sha256').update(bytes).digest('hex');
const provenance=read('provenance.json');
for(const [name,expected] of Object.entries(provenance.publishedFiles)) {
  const path=resolve(root,name);
  assert.ok(path.startsWith(root+sep),'Evidence path must stay inside the example directory');
  assert.equal(sha256(readFileSync(path)),expected,`${name}: published checksum changed`);
}
assert.equal(provenance.testedCommit,null,'Historical working trees must not be assigned a later commit');
const rules=readFileSync('fixtures/library-context/business-rules.md');
assert.equal(sha256(rules),provenance.sourceRequirement.sha256);
const ruleLines=rules.toString('utf8').split(/\r?\n/);
assert.match(ruleLines[4],/atomically decrements available copies by one/);
const maintained=read('maintained-scenario.json'),ai=read('ai-scenario.json'),raw=read('ai-model-output.json');
for(const scenario of [maintained,ai]) {
  const validation=validateScenario(scenario);
  assert.equal(validation.valid,true,JSON.stringify(validation.errors));
}
assert.equal(maintained.steps.length,17);
const stock=maintained.steps.find(step=>step.id==='borrowed-stock');
assert.equal(stock.check.queryId,'book-by-id');
assert.equal(stock.check.assertion.path,'$.availableCopies');
assert.equal(stock.check.assertion.expected.literal,0);
assert.equal(maintained.sourceRefs.find(source=>source.id==='library-rules').contentSha256,provenance.sourceRequirement.sha256);
assert.deepEqual(raw.steps,ai.steps,'Published raw model steps differ from the executed scenario');
assert.equal(ai.steps.length,6);
const reference=read('reference-execution.json'),defect=read('defect-execution.json'),live=read('ai-execution.json');
for(const result of [reference,defect,live]) {
  assert.equal(result.steps.length,result.totalSteps);
  for(const [status,count] of Object.entries(result.counts)) assert.equal(result.steps.filter(step=>step.status===status).length,count);
  assert.equal(result.cleanup.status,'PASSED');
}
assert.equal(reference.scenarioOrigin,'MAINTAINED_FIXTURE');
assert.equal(defect.scenarioOrigin,'MAINTAINED_FIXTURE');
assert.equal(live.scenarioOrigin,'UNEDITED_MODEL_DRAFT');
assert.equal(reference.status,'PASSED');
assert.deepEqual(reference.counts,{PASSED:17,FAILED:0,SKIPPED:0});
assert.equal(defect.status,'FAILED');
assert.deepEqual(defect.counts,{PASSED:7,FAILED:1,SKIPPED:9});
const failure=defect.steps.find(step=>step.id==='borrowed-stock');
assert.equal(failure.status,'FAILED'); assert.equal(failure.expected,0); assert.equal(failure.assertedActual,1);
assert.equal(live.status,'PASSED'); assert.equal(live.target,'reference');
assert.deepEqual(live.counts,{PASSED:6,FAILED:0,SKIPPED:0});
assert.deepEqual(live.steps.map(step=>step.id),ai.steps.map(step=>step.id));
const java=readFileSync(resolve(root,'generated-code.md'),'utf8');
assert.match(java,/librarySteps\.verifyBorrowedStock\(\);/);
assert.match(java,/BORROWED_STOCK_EXPECTED = 0L;/);
assert.match(java,/verifyValue\(BORROWED_STOCK_PATH, BORROWED_STOCK_EXPECTED, stored\.getAvailableCopies\(\)\)/);
console.log(`PASS ${Object.keys(provenance.publishedFiles).length} evidence checksums, requirement/scenario linkage, 17-step fixture results and separate six-step raw AI result. No provider or Docker calls.`);
