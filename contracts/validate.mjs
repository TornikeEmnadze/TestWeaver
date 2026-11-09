import Ajv2020 from 'ajv/dist/2020.js';
import { readFileSync } from 'node:fs';
import { createHash } from 'node:crypto';

const schema = JSON.parse(readFileSync(new URL('./scenario-v1.schema.json', import.meta.url)));
const shape = new Ajv2020({ allErrors: true, strict: false }).compile(schema);

// Canonical JSON object-key ordering for approval content hashes; arrays preserve order.
function canonical(value) {
  if (Array.isArray(value)) return value.map(canonical);
  if (value && typeof value === 'object') return Object.fromEntries(Object.keys(value).sort().map(k => [k, canonical(value[k])]));
  return value;
}
export function contentHash(scenario) {
  const { approval, ...content } = scenario;
  return createHash('sha256').update(JSON.stringify(canonical(content))).digest('hex');
}

export function validateScenario(scenario) {
  if (!shape(scenario)) return { valid: false, errors: shape.errors.map(e => `${e.instancePath || '/'} ${e.message}`) };
  const errors = [];
  const sourceIds = new Set();
  for (const ref of scenario.sourceRefs) {
    if (sourceIds.has(ref.id)) errors.push(`Duplicate source ${ref.id}`);
    sourceIds.add(ref.id);
    if (ref.locator.lineStart > ref.locator.lineEnd) errors.push(`Reversed source range ${ref.id}`);
  }
  const types = new Map(), available = new Set();
  for (const variable of scenario.variables) {
    if (types.has(variable.name)) errors.push(`Duplicate variable ${variable.name}`);
    types.set(variable.name, variable.valueType);
    if (variable.initial) {
      if (variable.initial.valueType !== variable.valueType) errors.push(`Initial type mismatch ${variable.name}`);
      available.add(variable.name);
    }
  }
  const seen = new Set();
  const checkBinding = value => {
    if (!value || typeof value !== 'object') return;
    if (value.fromVariable && !available.has(value.fromVariable)) errors.push(`Unresolved variable ${value.fromVariable}`);
    if (value.leftVariable && (!available.has(value.leftVariable) || types.get(value.leftVariable) !== 'integer')) errors.push(`Arithmetic requires available integer ${value.leftVariable}`);
    if (Array.isArray(value.sourceRefs)) for (const ref of value.sourceRefs) if (!sourceIds.has(ref)) errors.push(`Unknown source ${ref}`);
    for (const child of Object.values(value)) if (child && typeof child === 'object') checkBinding(child);
  };
  for (const step of scenario.steps) {
    if (seen.has(step.id)) errors.push(`Duplicate step ${step.id}`);
    for (const dep of step.dependsOn) if (!seen.has(dep)) errors.push(`Unresolved or forward dependency ${dep}`);
    // Requests must bind values from fixtures or earlier steps, never their own response.
    checkBinding({ parameters: step.parameters, body: step.body, sourceRefs: step.sourceRefs });
    for (const extract of step.extract ?? []) {
      if (types.get(extract.variable) !== extract.valueType) errors.push(`Undeclared or mismatched extraction ${extract.variable}`);
      if (available.has(extract.variable)) errors.push(`Variable already assigned ${extract.variable}`);
      available.add(extract.variable);
    }
    checkBinding({ assertions: step.assertions, check: step.check });
    if (step.type === 'poll' && step.intervalMs > step.timeoutMs) errors.push(`Poll interval exceeds timeout ${step.id}`);
    seen.add(step.id);
  }
  if (scenario.contextSnapshotId !== scenario.graphSnapshotId) errors.push('Context/graph snapshot mismatch');
  if (scenario.approval.status === 'APPROVED') {
    if (scenario.unresolvedQuestions.some(q => q.required)) errors.push('Required questions block approval');
    if (scenario.approval.scenarioVersion !== scenario.version || scenario.approval.contextSnapshotId !== scenario.contextSnapshotId) errors.push('Stale approval');
    if (scenario.approval.contentSha256 !== contentHash(scenario)) errors.push('Approval content changed');
  }
  return { valid: errors.length === 0, errors };
}
