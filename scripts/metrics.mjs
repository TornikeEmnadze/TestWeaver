const terminal = new Set(["PASSED", "FAILED", "ERROR", "CANCELLED", "TIMED_OUT"]);
const number = value => typeof value === "number" && Number.isFinite(value) && value >= 0 ? value : null;
const firstNumber = (...values) => values.map(number).find(value => value !== null) ?? null;

export function episode(job, artifacts = {}) {
  const metadata = artifacts["provider.json"] ?? {};
  const attempt = artifacts["provider-attempt.json"] ?? {};
  const failure = artifacts["generation-error.json"] ?? {};
  const usage = metadata.usage ?? {};
  const isLive = metadata.liveCall === true || attempt.liveCall === true;
  return {
    jobId: job.id, projectId: job.project_id, scenarioId: job.scenario_id,
    kind: job.kind, status: job.status, createdAt: job.created_at,
    provider: metadata.provider ?? attempt.provider ?? failure.provider ?? null,
    model: metadata.model ?? attempt.model ?? null,
    promptVersion: metadata.promptVersion ?? attempt.promptVersion ?? null,
    promptSha256: metadata.promptSha256 ?? null,
    liveAttempt: isLive, originalJobId: metadata.originalJobId ?? null,
    mode: metadata.provider === "manual-review" ? "corrected" : isLive ? "live" : metadata.provider === "fixture" ? "fixture" : job.result?.mode ?? null,
    failureStage: failure.stage ?? null,
    errorType: failure.errorType ?? null,
    providerInvocations: firstNumber(failure.providerInvocations, isLive && metadata.liveCall === true ? 1 : null),
    timeoutMs: firstNumber(attempt.timeoutMs), retryCount: firstNumber(attempt.retryCount, failure.retryCount),
    fallbackTriggered: typeof attempt.fallbackTriggered === "boolean" ? attempt.fallbackTriggered : null,
    latencyMs: firstNumber(metadata.latencyMs),
    inputTokens: firstNumber(usage.promptTokenCount, usage.input_tokens, usage.inputTokens, usage.prompt_tokens),
    outputTokens: firstNumber(usage.candidatesTokenCount, usage.output_tokens, usage.outputTokens, usage.completion_tokens),
    totalTokens: firstNumber(usage.totalTokenCount, usage.total_tokens),
    cacheReadTokens: firstNumber(usage.cachedContentTokenCount, usage.input_tokens_details?.cached_tokens),
    costUsd: firstNumber(usage.cost_usd, usage.cost),
    providerOutputSaved: Boolean(artifacts["provider-output-present"]),
    rawDraftAccepted: isLive && job.status === "PASSED" && Boolean(job.scenario_id),
  };
}

export function summarize(episodes) {
  const live = episodes.filter(row => row.liveAttempt && terminal.has(row.status));
  const latencies = live.map(row => row.latencyMs).filter(value => number(value) !== null).sort((a, b) => a - b);
  const metric = key => {
    const known = live.map(row => row[key]).filter(value => number(value) !== null);
    return { total: known.length ? known.reduce((sum, value) => sum + value, 0) : null, measured: known.length, population: live.length };
  };
  const count = rows => Object.fromEntries([...new Set(rows.map(row => row.status))].sort().map(status => [status, rows.filter(row => row.status === status).length]));
  const byOrigin = {};
  for (const row of episodes.filter(row => row.kind === "EXECUTION")) {
    const origin = row.scenarioOrigin ?? "unknown";
    byOrigin[origin] ??= {};
    byOrigin[origin][row.status] = (byOrigin[origin][row.status] ?? 0) + 1;
  }
  const mid = Math.floor(latencies.length / 2);
  return {
    jobs: episodes.length, jobStatuses: count(episodes), liveAttempts: live.length,
    rawDraftsAccepted: live.filter(row => row.rawDraftAccepted).length,
    rawAcceptanceRate: live.length ? live.filter(row => row.rawDraftAccepted).length / live.length : null,
    livePlanningFailures: live.filter(row => row.status !== "PASSED").length,
    correctedDrafts: episodes.filter(row => row.mode === "corrected" && row.status === "PASSED").length,
    providerLatency: { samples: latencies.length,
      p50Ms: latencies.length ? latencies.length % 2 ? latencies[mid] : (latencies[mid - 1] + latencies[mid]) / 2 : null,
      p95Ms: latencies.length >= 20 ? latencies[Math.ceil(latencies.length * .95) - 1] : null },
    inputTokens: metric("inputTokens"), outputTokens: metric("outputTokens"), totalTokens: metric("totalTokens"), costUsd: metric("costUsd"),
    cache: { measured: live.filter(row => number(row.cacheReadTokens) !== null).length,
      hits: live.filter(row => number(row.cacheReadTokens) !== null && row.cacheReadTokens > 0).length },
    fallback: { measured: live.filter(row => typeof row.fallbackTriggered === "boolean").length,
      triggered: live.filter(row => row.fallbackTriggered === true).length },
    executionsByOrigin: byOrigin,
  };
}

export function markdown(report) {
  const stats = report.metrics;
  const value = metric => metric.total === null ? "Unknown" : `${metric.total} (${metric.measured}/${metric.population} attempts measured)`;
  const rate = stats.rawAcceptanceRate === null ? "N/A" : `${(stats.rawAcceptanceRate * 100).toFixed(1)}% (${stats.rawDraftsAccepted}/${stats.liveAttempts})`;
  return [
    "# TestWeaver development metrics", "", `Captured: ${report.capturedAt}. Jobs created on or before ${report.createdBefore}.`, "",
    "This report reads saved job evidence. It makes no model calls and does not execute tests. These are development records, not a held-out evaluation.", "",
    "| Measure | Observed |", "| --- | --- |", `| Jobs read | ${stats.jobs} |`,
    `| Terminal live planning attempts | ${stats.liveAttempts} |`, `| Raw live drafts accepted | ${rate} |`,
    `| Live planning failures | ${stats.livePlanningFailures} |`, `| Corrected drafts accepted (separate population) | ${stats.correctedDrafts} |`,
    `| Provider latency p50 | ${stats.providerLatency.p50Ms ?? "N/A"} ms; ${stats.providerLatency.samples} samples |`,
    `| Provider latency p95 | ${stats.providerLatency.p95Ms ?? "N/A — fewer than 20 measured attempts"} |`,
    `| Input tokens | ${value(stats.inputTokens)} |`, `| Output tokens | ${value(stats.outputTokens)} |`, `| Total tokens reported | ${value(stats.totalTokens)} |`,
    `| Observed cost in USD | ${value(stats.costUsd)} |`,
    `| Cache hits | ${stats.cache.hits}; cache data available for ${stats.cache.measured}/${stats.liveAttempts} attempts |`,
    `| Fallbacks | ${stats.fallback.triggered}; policy data available for ${stats.fallback.measured}/${stats.liveAttempts} attempts |`, "",
    "## Execution outcomes by scenario origin", "", "| Origin | Outcomes |", "| --- | --- |",
    ...Object.entries(stats.executionsByOrigin).map(([origin, statuses]) => `| ${origin} | ${Object.entries(statuses).map(([status, count]) => `${status}: ${count}`).join(", ")} |`), "",
    "An accepted draft passed schema/source validation; it is not necessarily approved, compiled or correct. Corrected and edited executions are never counted as unedited-model success. A seeded-defect test may correctly have FAILED status.", "",
    "Missing cost, cache, retry or historical failure-stage data stays unknown. Free-tier configuration is not billing evidence. Token counts are not dollar savings. No caching or model-quality improvement is inferred from different prompts.", "",
    "History is paged under a creation-time cutoff. Jobs can finish during collection, so this is not a transactionally consistent database snapshot. No latency or quality pass threshold has been established from this small development sample.", "",
  ].join("\n");
}
