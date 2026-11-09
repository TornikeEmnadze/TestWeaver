import assert from "node:assert/strict";
import { randomUUID, createHash } from "node:crypto";
import { readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { spawnSync } from "node:child_process";

const base = "http://127.0.0.1:8080/api";
const project = `import-${randomUUID().slice(0, 8)}`;
const documents = [
  { name: "openapi.json", kind: "OPENAPI", body: readFileSync("fixtures/library-context/openapi.json", "utf8") },
  { name: "business-rules.md", kind: "MARKDOWN", body: readFileSync("fixtures/library-context/business-rules.md", "utf8") },
];
async function request(path, body, expected = 200) {
  const response = await fetch(base + path, {
    method: body === undefined ? "GET" : "POST",
    headers: { "Content-Type": "application/json" },
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(30000),
  });
  const text = await response.text();
  assert.equal(response.status, expected, `${path}: ${text.slice(0, 500)}`);
  return text ? JSON.parse(text) : null;
}
function docker(...args) {
  const result = spawnSync("docker", args, { encoding: "utf8", timeout: 60000 });
  assert.equal(result.status, 0, result.stderr);
  return result.stdout.trim();
}
async function ready() {
  for (let attempt = 0; attempt < 45; attempt++) {
    try { await request("/projects/library/snapshots/library-v1/context/borrowBook"); return; } catch {}
    await new Promise(resolve => setTimeout(resolve, 1000));
  }
  throw new Error("Neo4j did not recover in time");
}

await request("/projects/library/imports", { documents }, 400);
await request(`/projects/${project}/imports`, { documents: [{ name: "broken.json", kind: "OPENAPI", body: "not json" }] }, 400);
const imported = await request(`/projects/${project}/imports`, { documents });
assert.equal(imported.importStatus, "READY");
const path = `/projects/${project}/snapshots/${imported.snapshotId}`;
const graph = await request(`${path}/graph`);
const operationCount = Object.values(JSON.parse(documents[0].body).paths).reduce((sum, item) => sum + Object.values(item).filter(op => op.operationId).length, 0);
assert.equal(graph.storage, "NEO4J");
assert.equal(graph.nodes.length, operationCount + 2);
assert.equal(graph.edges.length, operationCount);
assert.ok(graph.nodes.every(node => node.projectId === project && node.snapshotId === imported.snapshotId && node.reviewStatus === "UNREVIEWED"));
await request(`/projects/another-project/snapshots/${imported.snapshotId}/graph`, undefined, 404);
const operation = graph.nodes.find(node => node.kind === "Operation");
await request(`${path}/context/${operation.id}`, undefined, 404);
const source = await request(`/projects/${project}/documents/${operation.documentId}`);
assert.equal(createHash("sha256").update(source.body).digest("hex"), source.content_sha256);
assert.equal(operation.sourceSha256, source.content_sha256);
const job = await request(`/jobs/${imported.jobId}`);
assert.equal(job.kind, "IMPORT");
assert.equal(job.artifacts.length, 5);
for (const artifact of job.artifacts) {
  const response = await fetch(`${base}/artifacts/${artifact.id}`);
  assert.equal(response.status, 200);
  assert.equal(createHash("sha256").update(Buffer.from(await response.arrayBuffer())).digest("hex"), artifact.sha256);
}
await request(`/jobs/${imported.jobId}/feedback`, { rating: 4, worked: "Source pointers preserved", failed: "", suggestion: "Review candidate relationships next", reusable: true });
const retried = await request(`${path}/retry`, {});
assert.equal(retried.importStatus, "READY");
assert.deepEqual(await request(`${path}/graph`), graph);
assert.equal((await request(`/jobs/${retried.jobId}`)).feedback_context.length, 1);
const changed = await request(`/projects/${project}/imports`, { documents: [{ ...documents[1], body: documents[1].body + "\nAdditional requirement.\n" }] });
const changedGraph = await request(`/projects/${project}/snapshots/${changed.snapshotId}/graph`);
assert.notEqual(changedGraph.nodes[0].documentId, graph.nodes.find(node => node.name === "business-rules.md").documentId);
assert.deepEqual(await request(`${path}/graph`), graph);
console.log("PASS import, hashes, source versioning, scoped graph, unreviewed exclusion, artifacts and feedback reuse");

const immutable = spawnSync("docker", ["compose", "exec", "-T", "platform-db", "psql", "-U", "testweaver", "-d", "testweaver", "-v", "ON_ERROR_STOP=1", "-c",
  `UPDATE source_document_version SET body='changed' WHERE project_id='${project}' AND id='${operation.documentId}'`], { encoding: "utf8" });
assert.notEqual(immutable.status, 0);
assert.match(immutable.stderr, /immutable/);
console.log("PASS PostgreSQL rejects source mutation");

let failed;
try {
  docker("compose", "stop", "neo4j");
  await request(`${path}/graph`, undefined, 503);
  failed = await request(`/projects/${project}/imports`, { documents });
  assert.equal(failed.importStatus, "FAILED");
  const failure = await request(`/jobs/${failed.jobId}`);
  assert.equal(failure.status, "ERROR");
  assert.ok(failure.artifacts.some(artifact => artifact.name === "sources.json"));
  await request(`/projects/${project}/snapshots/${failed.snapshotId}/graph`, undefined, 503);
} finally {
  docker("compose", "start", "neo4j");
}
await ready();
const recovered = await request(`/projects/${project}/snapshots/${failed.snapshotId}/retry`, {});
assert.equal(recovered.importStatus, "READY");
const recoveredGraph = await request(`/projects/${project}/snapshots/${failed.snapshotId}/graph`);
assert.equal(recoveredGraph.nodes.length, graph.nodes.length);
assert.equal(recoveredGraph.edges.length, graph.edges.length);
assert.deepEqual(await request(`${path}/graph`), graph);
console.log("PASS Neo4j outage returns 503; saved failed import recovers without duplicate facts");
mkdirSync(".artifacts", { recursive: true });
writeFileSync(".artifacts/m2-smoke-results.json", JSON.stringify({ checkedAt: new Date().toISOString(), project, imported, retried, changed, failed, recovered, nodes: graph.nodes.length, edges: graph.edges.length }, null, 2));
