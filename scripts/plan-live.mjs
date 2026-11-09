import assert from "node:assert/strict";
import { mkdirSync, writeFileSync } from "node:fs";

const [project, provider = "gemini", workflow = "library-cycle"] = process.argv.slice(2);
if (!project || !["gemini", "openai"].includes(provider)) {
  throw new Error("Usage: node scripts/plan-live.mjs <reviewed-project> [gemini|openai] [library-cycle|vendor-timeout]");
}
const base = "http://127.0.0.1:8080/api";
async function request(path, body) {
  const response = await fetch(base + path, {
    method: body === undefined ? "GET" : "POST",
    headers: { "Content-Type": "application/json" },
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(110000),
  });
  const value = await response.json();
  assert.equal(response.status, 200, JSON.stringify(value));
  return value;
}

const state = await request(`/projects/${encodeURIComponent(project)}/context-state`);
assert.ok(state.active_snapshot_id, "Approve the latest project context first.");
const providers = await request("/providers");
assert.ok(providers.some(item => item.name === provider && item.available), "Configure the selected provider first.");
const result = await request(`/projects/${encodeURIComponent(project)}/plans`, {
  snapshotId: state.active_snapshot_id, workflow, provider,
});
const job = await request(`/jobs/${result.jobId}`);
const directory = `.artifacts/live-${result.jobId}`;
mkdirSync(directory, { recursive: true });
writeFileSync(`${directory}/job.json`, JSON.stringify(job, null, 2));
for (const artifact of job.artifacts) {
  assert.match(artifact.name, /^[a-z0-9.-]+$/i);
  const response = await fetch(`${base}/artifacts/${artifact.id}`);
  assert.equal(response.status, 200);
  writeFileSync(`${directory}/${artifact.name}`, Buffer.from(await response.arrayBuffer()));
}
if (result.scenarioId) {
  const scenario = await request(`/scenarios/${result.scenarioId}`);
  writeFileSync(`${directory}/scenario-version.json`, JSON.stringify(scenario, null, 2));
  console.log(JSON.stringify({ ...result, status: job.status, provider, directory,
    steps: scenario.body.steps.length, unresolvedQuestions: scenario.body.unresolvedQuestions,
    approval: scenario.body.approval.status }, null, 2));
} else {
  console.log(JSON.stringify({ ...result, provider, directory, error: job.result }, null, 2));
  process.exitCode = 1;
}
