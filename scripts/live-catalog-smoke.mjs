import { randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
const token = readFileSync(".env", "utf8")
  .split(/\r?\n/)
  .find((line) => line.startsWith("DEMO_FIXTURE_TOKEN="))
  ?.split("=")
  .slice(1)
  .join("=");
if (!token) throw new Error("Missing DEMO_FIXTURE_TOKEN");
const run = randomUUID();
try {
  const result = await fetch("http://127.0.0.1:8083/books/import", {
    method: "POST",
    headers: { "Content-Type": "application/json", "X-Test-Run-Id": run },
    body: JSON.stringify({ isbn: "9780140328721" }),
    signal: AbortSignal.timeout(20000),
  });
  const body = await result.json();
  if (!result.ok)
    throw new Error(
      `Live catalog lookup failed: HTTP ${result.status} ${body.code ?? ""}`,
    );
  console.log(
    JSON.stringify(
      { mode: "LIVE_OPEN_LIBRARY", status: "PASSED", book: body },
      null,
      2,
    ),
  );
} finally {
  const cleanup = await fetch(`http://127.0.0.1:8083/fixtures/${run}`, {
    method: "DELETE",
    headers: { "X-Fixture-Token": token },
    signal: AbortSignal.timeout(10000),
  });
  if (!cleanup.ok)
    throw new Error(`Fixture cleanup failed: HTTP ${cleanup.status}`);
}
