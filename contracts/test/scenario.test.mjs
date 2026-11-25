import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { validateScenario, contentHash } from '../validate.mjs';

const fixture = () => JSON.parse(readFileSync(new URL('../examples/valid-foundation.json', import.meta.url)));
test('valid fixture binds extracted value into later request', () => assert.equal(validateScenario(fixture()).valid, true));
for (const name of ['library-cycle', 'vendor-timeout', 'catalog-errors']) {
  test(`${name} uses the shared scenario contract`, () => {
    const scenario = JSON.parse(readFileSync(new URL(`../../fixtures/library-context/${name}.json`, import.meta.url)));
    const result = validateScenario(scenario);
    assert.equal(result.valid, true, result.errors.join('\n'));
  });
}
const invalid = (name, change) => test(name, () => { const s = fixture(); change(s); assert.equal(validateScenario(s).valid, false); });
invalid('reject unresolved value', s => { s.steps[1].body.resourceId.fromVariable = 'missing'; });
invalid('reject forward dependency', s => { s.steps[0].dependsOn = ['use']; });
invalid('reject unknown source', s => { s.steps[0].sourceRefs = ['missing']; });
invalid('reject raw SQL', s => { s.steps[1].sql = 'SELECT 1'; });
invalid('reject string/number confusion', s => { s.variables[0].initial = { valueType: 'integer', literal: '1' }; });
invalid('reject duplicate extraction', s => { s.steps[1].extract = s.steps[0].extract; });
invalid('reject stale approval after editing', s => {
  s.approval = { status: 'APPROVED', scenarioVersion: 1, contextSnapshotId: s.contextSnapshotId, mappingVersion: 'm1', reviewer: 'local', approvedAt: '2026-10-24T00:00:00Z', contentSha256: contentHash(s) };
  s.steps[0].expectedStatus = 202;
});
invalid('required unresolved questions block approval', s => {
  s.unresolvedQuestions = [{id:'q1',text:'Which requirement?',required:true}];
  s.approval = {status:'APPROVED',scenarioVersion:1,contextSnapshotId:s.contextSnapshotId,mappingVersion:'m1',reviewer:'local',approvedAt:'2026-10-24T00:00:00Z',contentSha256:contentHash(s)};
});
test('exact decimal values remain strings; null and absent are distinct', () => {
  const s = fixture();
  s.variables.push({name:'amount',valueType:'decimal',initial:{valueType:'decimal',literal:'10.01'}});
  s.steps[1].assertions = [
    {path:'$.optional',operator:'absent',sourceRefs:['foundation-rule']},
    {path:'$.nullable',operator:'equals',expected:{valueType:'null',literal:null},sourceRefs:['foundation-rule']}
  ];
  assert.equal(validateScenario(s).valid, true);
});
