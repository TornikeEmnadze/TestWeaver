import { mkdirSync, writeFileSync } from "node:fs";
import { createHash } from "node:crypto";
import { episode, summarize, markdown } from "./metrics.mjs";

const base = "http://127.0.0.1:8080/api";
const createdBefore = new Date().toISOString();
async function read(path) {
  const response = await fetch(base + path, { signal: AbortSignal.timeout(20000) });
  if (!response.ok) throw new Error(`Evidence request failed: HTTP ${response.status}`);
  return response;
}
const jobs = [];
const seen = new Set();
for (let offset = 0; ; offset += 100) {
  const page = await (await read(`/jobs?offset=${offset}&createdBefore=${encodeURIComponent(createdBefore)}`)).json();
  for (const job of page) {
    if (seen.has(job.id)) throw new Error("Duplicate job while paging; evidence collection stopped.");
    seen.add(job.id); jobs.push(job);
  }
  if (page.length < 100) break;
}
const entries = [];
const scenarioModes = new Map();
const editedParents = new Map();
for (const item of jobs) {
  if (!["SCENARIO", "EXECUTION"].includes(item.kind)) { entries.push(episode(item)); continue; }
  const job = await (await read(`/jobs/${item.id}`)).json();
  const artifacts = {};
  for (const artifact of job.artifacts) {
    if (artifact.name === "provider-output.json") artifacts["provider-output-present"] = true;
    if (!["provider.json", "provider-attempt.json", "generation-error.json"].includes(artifact.name)) continue;
    const bytes = Buffer.from(await (await read(`/artifacts/${artifact.id}`)).arrayBuffer());
    if (createHash("sha256").update(bytes).digest("hex") !== artifact.sha256) throw new Error("Artifact hash mismatch; evidence collection stopped.");
    artifacts[artifact.name] = JSON.parse(bytes.toString("utf8"));
  }
  const entry = episode(job, artifacts);
  entries.push(entry);
  if (job.kind === "SCENARIO" && job.scenario_id) {
    scenarioModes.set(job.scenario_id, entry.mode ?? "unknown");
    if (entry.mode === "HUMAN_EDIT") {
      const scenario = await (await read(`/scenarios/${job.scenario_id}`)).json();
      editedParents.set(job.scenario_id, scenario.parent_id);
    }
  }
}
for (const entry of entries.filter(entry => entry.kind === "EXECUTION")) {
  const origin = scenarioModes.get(entry.scenarioId) ?? "unknown";
  entry.scenarioOrigin = origin;
  if (origin === "HUMAN_EDIT") {
    let ancestor = entry.scenarioId;
    const visited = new Set();
    while (editedParents.has(ancestor) && !visited.has(ancestor)) { visited.add(ancestor); ancestor = editedParents.get(ancestor); }
    entry.scenarioOrigin = `edited-${scenarioModes.get(ancestor) ?? "unknown"}`;
  }
}
const report = { schemaVersion: "1.0", capturedAt: new Date().toISOString(), createdBefore, metrics: summarize(entries), episodes: entries };
mkdirSync(".artifacts/metrics", { recursive: true });
mkdirSync("docs", { recursive: true });
const name = report.capturedAt.replace(/[:.]/g, "-");
writeFileSync(`.artifacts/metrics/${name}.json`, JSON.stringify(report, null, 2));
writeFileSync(`.artifacts/metrics/${name}.jsonl`, entries.map(entry => JSON.stringify(entry)).join("\n") + "\n");
writeFileSync("docs/METRICS_REPORT.md", markdown(report));
console.log(JSON.stringify({ jobsRead: jobs.length, liveAttempts: report.metrics.liveAttempts, rawDraftsAccepted: report.metrics.rawDraftsAccepted,
  correctedDrafts: report.metrics.correctedDrafts, report: "docs/METRICS_REPORT.md", evidence: `.artifacts/metrics/${name}.json` }, null, 2));
