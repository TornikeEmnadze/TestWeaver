# Inspectable development evidence

This example links a source requirement to scenario JSON, generated Java and actual saved execution results. It was exported on **November 9, 2026**; no new AI call or test execution was made for this export.

## Maintained suite: defect detection

Read these in order:

1. [Inventory requirement](requirement.md): import starts at one available copy; borrow decrements it.
2. [Maintained scenario](maintained-scenario.json): find the `borrowed-stock` step and its expected value of zero. The JSON was authored as a fixture; only its Java implementation was generated.
3. [Generated Java excerpts](generated-code.md): test method → step → constant → named JDBC query.
4. [Reference result](reference-execution.json): 17 passed, zero failed.
5. [Seeded-defect result](defect-execution.json): seven passed, the stock check failed (expected 0, actual 1), and nine dependent steps were skipped. Cleanup passed.

Both executions were recorded on **November 7, 2026** and used the same scenario. This establishes that the maintained assertions and execution pipeline can detect the seeded defect. It does **not** establish AI-generated defect detection.

## Separate AI feasibility example

The [original model JSON](ai-model-output.json), [approved execution scenario](ai-scenario.json) and [six-step result](ai-execution.json) describe the unedited Gemini planning-v3 draft executed on **November 8, 2026**. The model's steps match the executed scenario's steps; the platform adds approval/version metadata. All six steps passed against the reference service. There is no corresponding AI-versus-seeded-defect result in this sample. Inventory and idempotency assertions were absent.

## Verification and reproduction

After `npm ci`, run `npm run check:evidence` from the repository root. It checks the published file hashes, scenario contracts, requirement citation, stock-failure values and separation of maintained versus model-generated evidence. It does not rerun Java or contact a provider. To reproduce the maintained reference/defect checks, follow [the setup instructions](../../README.md#run-locally) and run `node scripts/smoke-m1.mjs`.

[Provenance](provenance.json) records original artifact hashes, observation dates and local job IDs. Published excerpts have their own hashes. **Tested commit: unavailable**—the repository had no commits when these runs were made. A future commit cannot retrospectively identify those working trees. Before the formal evaluation, commit the implementation and record that commit alongside newly repeated runs.

Execution excerpts omit transient identifiers, HTTP bodies, environment configuration and logs. Scenario data is synthetic. Credentials, private feedback and full provider prompts remain local. These development examples were used while building the system and must not become the independent benchmark.
