import test from "node:test";
import assert from "node:assert/strict";
import { episode, summarize, markdown } from "../metrics.mjs";

test("OpenRouter usage keeps reported cost separate from missing billing data", () => {
  const row=episode({kind:"SCENARIO",status:"PASSED",scenario_id:"s"},{"provider.json":{provider:"openrouter",liveCall:true,usage:{prompt_tokens:12,completion_tokens:7,total_tokens:19,cost:0.00004}}});
  assert.equal(row.inputTokens,12); assert.equal(row.outputTokens,7); assert.equal(row.totalTokens,19); assert.equal(row.costUsd,0.00004);
});

test("failed live outputs remain failures even when a corrected draft passes", () => {
  const raw = episode({ id: "raw", kind: "SCENARIO", status: "ERROR" }, { "provider.json": { provider: "gemini", liveCall: true, usage: { promptTokenCount: 100, candidatesTokenCount: 30 } } });
  const corrected = episode({ id: "fixed", kind: "SCENARIO", status: "PASSED", scenario_id: "s1" }, { "provider.json": { provider: "manual-review", originalJobId: "raw", liveCall: false } });
  const report = summarize([raw, corrected]);
  assert.equal(report.liveAttempts, 1); assert.equal(report.rawAcceptanceRate, 0); assert.equal(report.correctedDrafts, 1);
  assert.equal(report.inputTokens.total, 100); assert.equal(report.costUsd.total, null);
});

test("unknown telemetry is not zero and provider failures are counted without a valid output", () => {
  const row = episode({ status: "ERROR", kind: "SCENARIO" }, { "provider-attempt.json": { provider: "gemini", liveCall: true, timeoutMs: 90000, retryCount: 0, fallbackTriggered: false }, "generation-error.json": { stage: "provider", providerInvocations: 1 } });
  const report = summarize([row]);
  assert.equal(row.failureStage, "provider"); assert.equal(row.retryCount, 0);
  assert.equal(report.liveAttempts, 1); assert.equal(report.inputTokens.total, null); assert.equal(report.cache.measured, 0);
  assert.equal(report.fallback.measured, 1); assert.equal(report.fallback.triggered, 0);
});

test("provider usage formats, median and minimum p95 sample count are explicit", () => {
  const rows = Array.from({ length: 20 }, (_, index) => episode({ kind: "SCENARIO", status: "PASSED", scenario_id: `s${index}` }, { "provider.json": {
    provider: "openai", liveCall: true, latencyMs: index + 1,
    usage: { input_tokens: 2, output_tokens: 1, total_tokens: 3, input_tokens_details: { cached_tokens: 0 } },
  } }));
  assert.equal(summarize(rows).providerLatency.p50Ms, 10.5);
  assert.equal(summarize(rows).providerLatency.p95Ms, 19);
  assert.equal(summarize(rows.slice(0, 19)).providerLatency.p95Ms, null);
  assert.equal(summarize(rows).cache.measured, 20); assert.equal(summarize(rows).totalTokens.total, 60);
});

test("empty reports and metrics exports do not leak prompts or confuse job success with execution", () => {
  const row = episode({ kind: "EXECUTION", status: "PASSED" }, { "provider.json": { prompt: "private text", instructions: "private rules", corrections: "private notes" } });
  assert.equal(JSON.stringify(row).includes("private"), false);
  const empty = summarize([]);
  assert.equal(empty.rawAcceptanceRate, null);
  assert.match(markdown({ metrics: empty, capturedAt: "now", createdBefore: "now" }), /Unknown/);
  assert.deepEqual(summarize([{ ...row, scenarioOrigin: "corrected" }]).executionsByOrigin, { corrected: { PASSED: 1 } });
});
