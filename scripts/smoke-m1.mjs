import assert from "node:assert/strict";
import { createHash, randomUUID } from "node:crypto";
import { readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { spawnSync } from "node:child_process";
import { validateScenario } from "../contracts/validate.mjs";

const env = Object.fromEntries(
  readFileSync(".env", "utf8")
    .split(/\r?\n/)
    .filter((line) => /^[A-Z_]+=/.test(line))
    .map((line) => {
      const i = line.indexOf("=");
      return [line.slice(0, i), line.slice(i + 1)];
    }),
);
const base = "http://127.0.0.1:8080/api";
async function request(path, body, status = 200) {
  const response = await fetch(base + path, {
    method: body === undefined ? "GET" : "POST",
    headers: { "Content-Type": "application/json" },
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(20000),
  });
  const text = await response.text();
  assert.equal(response.status, status, `${path}: ${text.slice(0, 500)}`);
  return text ? JSON.parse(text) : null;
}
async function approved(workflow) {
  const prepared = await request("/library/scenarios", { workflow });
  const scenario = await request(`/scenarios/${prepared.scenarioId}`);
  assert.equal(validateScenario(scenario.body).valid, true);
  await request(`/scenarios/${scenario.id}/runs`, { target: "reference" }, 409);
  await request(
    `/scenarios/${scenario.id}/approve`,
    { contentHash: "wrong" },
    409,
  );
  await request(`/scenarios/${scenario.id}/approve`, {
    contentHash: scenario.content_sha256,
  });
  const approved = await request(`/scenarios/${scenario.id}`);
  assert.equal(
    validateScenario(approved.body).valid,
    true,
    "Server approval matches the shared contract/hash",
  );
  const prepareJob = await request(`/jobs/${prepared.jobId}`);
  assert(
    prepareJob.artifacts.some((file) => file.name === "graph-context.json"),
  );
  return approved;
}
async function run(scenario, target, expected) {
  const queued = await request(`/scenarios/${scenario.id}/runs`, { target });
  let job;
  const end = Date.now() + 240000;
  do {
    job = await request(`/jobs/${queued.jobId}`);
    if (["PASSED", "FAILED", "ERROR", "TIMED_OUT"].includes(job.status)) break;
    await new Promise((resolve) => setTimeout(resolve, 1500));
  } while (Date.now() < end);
  assert.equal(job.status, expected, JSON.stringify(job.result));
  assert.equal(job.result.cleanup.status, "PASSED");
  assert(job.artifacts.some((file) => file.name === "tests.zip"));
  assert(job.artifacts.some((file) => file.name === "results.json"));
  assert(job.artifacts.some((file) => file.name === "runner.log"));
  console.log(`PASS ${scenario.workflow} ${target}: ${job.status} (${job.id})`);
  return job;
}
const cycle = await approved("library-cycle");
const generated = await request(`/scenarios/${cycle.id}/generate`, {});
const generatedJob = await request(`/jobs/${generated.jobId}`);
const archive = generatedJob.artifacts.find(
  (file) => file.name === "tests.zip",
);
const buffer = Buffer.from(
  await (await fetch(base + `/artifacts/${archive.id}`)).arrayBuffer(),
);
assert.equal(createHash("sha256").update(buffer).digest("hex"), archive.sha256);
assert.equal(buffer.readUInt16LE(0), 0x4b50);
mkdirSync(".artifacts", { recursive: true });
writeFileSync(".artifacts/library-tests.zip", buffer);
console.log("PASS generated Maven archive and SHA-256");
const pass = await run(cycle, "reference", "PASSED");
assert.equal(pass.result.steps.length, 17);
assert(pass.result.steps.every((step) => step.status === "PASSED"));
assert.equal(
  pass.result.steps.find((step) => step.id === "restored-stock").attempts,
  1,
);
const defect = await run(cycle, "missing-stock-update", "FAILED");
assert.equal(
  defect.result.steps.find((step) => step.status === "FAILED").id,
  "borrowed-stock",
);
assert.equal(
  defect.result.steps.find((step) => step.status === "FAILED").assertedActual,
  1,
);
const timeout = await approved("vendor-timeout");
const timeoutRun = await run(timeout, "reference", "PASSED");
assert.equal(timeoutRun.result.steps[0].actualStatus, 504);
assert.equal(timeoutRun.result.steps[1].assertedActual, 0);

const feedback = {
  rating: 5,
  worked: "Integration-test fixture: report and artifacts retained.",
  failed: "Integration-test fixture: no observed issue.",
  suggestion: "Integration-test fixture: inspect inventory evidence.",
  reusable: true,
};
await request(`/jobs/${pass.id}/feedback`, { ...feedback, rating: 6 }, 400);
await request(`/jobs/${pass.id}/feedback`, feedback);
const next = await request("/library/scenarios", { workflow: "library-cycle" });
const nextJob = await request(`/jobs/${next.jobId}`);
assert(
  nextJob.feedback_context.some(
    (item) => item.job_id === pass.id && item.rating === 5,
  ),
);
await request(`/jobs/${pass.id}/feedback`, { ...feedback, reusable: false });
const revoked = await request("/library/scenarios", {
  workflow: "library-cycle",
});
assert(
  !(await request(`/jobs/${revoked.jobId}`)).feedback_context.some(
    (item) => item.job_id === pass.id,
  ),
);
assert(
  (await request(`/jobs/${next.jobId}`)).feedback_context.some(
    (item) => item.job_id === pass.id,
  ),
  "Prior feedback snapshot remains unchanged",
);
console.log(
  "PASS feedback validation, reuse, withdrawal and immutable job context",
);

const runId = randomUUID();
async function library(path, body, key) {
  const response = await fetch("http://127.0.0.1:8081" + path, {
    method: body === undefined ? "GET" : "POST",
    headers: {
      "Content-Type": "application/json",
      "X-Test-Run-Id": runId,
      ...(key ? { "Idempotency-Key": key } : {}),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(10000),
  });
  return { status: response.status, body: await response.json() };
}
try {
  const a = await library("/members", { name: "Concurrency A" }),
    b = await library("/members", { name: "Concurrency B" });
  const book = await library("/books/import", { isbn: "9780140328721" });
  assert.equal(
    (await library("/books/import", { isbn: "9780140328721" })).body.id,
    book.body.id,
  );
  const attempts = await Promise.all([
    library(
      "/loans",
      { memberId: a.body.id, bookId: book.body.id },
      "concurrent-a",
    ),
    library(
      "/loans",
      { memberId: b.body.id, bookId: book.body.id },
      "concurrent-b",
    ),
  ]);
  assert.deepEqual(attempts.map((result) => result.status).sort(), [200, 409]);
  const winner = attempts.find((result) => result.status === 200);
  assert.equal(
    (await library(`/books/${book.body.id}`)).body.availableCopies,
    0,
  );
  await library(`/loans/${winner.body.id}/return`, {});
  await library(`/loans/${winner.body.id}/return`, {});
  assert.equal(
    (await library(`/books/${book.body.id}`)).body.availableCopies,
    1,
  );
  for (const [isbn, status] of [
    ["0000000000002", 404],
    ["0000000000003", 502],
    ["0000000000004", 502],
  ])
    assert.equal((await library("/books/import", { isbn })).status, status);
  const sql = `SELECT count(*) FROM books WHERE run_id='${runId}' AND isbn LIKE '000%';`;
  const check = spawnSync(
    "docker",
    [
      "compose",
      "exec",
      "-T",
      "demo-db",
      "psql",
      "-U",
      "demo_library",
      "-d",
      "demo_library",
      "-tAc",
      sql,
    ],
    { encoding: "utf8", windowsHide: true },
  );
  assert.equal(check.status, 0, check.stderr);
  assert.equal(check.stdout.trim(), "0");
  console.log(
    "PASS concurrent stock protection, duplicate import/return and catalog error persistence",
  );
} finally {
  const cleanup = await fetch(`http://127.0.0.1:8081/fixtures/${runId}`, {
    method: "DELETE",
    headers: { "X-Fixture-Token": env.DEMO_FIXTURE_TOKEN },
  });
  assert.equal(cleanup.status, 204);
}
const writeAttempt = spawnSync(
  "docker",
  [
    "compose",
    "exec",
    "-T",
    "demo-db",
    "psql",
    "-v",
    "ON_ERROR_STOP=1",
    "-U",
    "library_assertions",
    "-d",
    "demo_library",
    "-c",
    "BEGIN; SET TRANSACTION READ WRITE; DELETE FROM members WHERE false; ROLLBACK;",
  ],
  { encoding: "utf8", windowsHide: true },
);
assert.notEqual(writeAttempt.status, 0);
assert.match(writeAttempt.stderr, /permission denied/);
console.log(
  "PASS assertion account cannot write even after disabling transaction read-only",
);
writeFileSync(
  ".artifacts/m1-smoke-results.json",
  JSON.stringify(
    {
      checkedAt: new Date().toISOString(),
      pass: pass.id,
      defect: defect.id,
      timeout: timeoutRun.id,
      generation: generated.jobId,
      feedbackReuseVerified: true,
      concurrencyVerified: true,
      readonlyVerified: true,
    },
    null,
    2,
  ),
);
console.log("Milestone 1 smoke passed. Live catalog access was not used.");
