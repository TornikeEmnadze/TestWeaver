import { spawn } from "node:child_process";
import { readFile, writeFile, mkdir, mkdtemp, rm } from "node:fs/promises";
import { existsSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, dirname, resolve, basename } from "node:path";
import { fileURLToPath } from "node:url";
import { createHash } from "node:crypto";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "..");
if (existsSync(join(root, ".env"))) {
  for (const line of (await readFile(join(root, ".env"), "utf8")).split(
    /\r?\n/,
  )) {
    const match = /^([A-Z_]+)=(.*)$/.exec(line);
    if (match && !process.env[match[1]]) process.env[match[1]] = match[2];
  }
}
const required = (name) => {
  if (!process.env[name]) throw new Error(`Missing ${name}`);
  return process.env[name];
};
const token = required("WORKER_TOKEN");
const fixtureToken = required("DEMO_FIXTURE_TOKEN");
const password = required("ASSERTION_DB_PASSWORD");
const platform = process.env.PLATFORM_URL ?? "http://127.0.0.1:8080";
const targets = {
  reference: {
    api: "http://demo-library:8080",
    fixture: "http://127.0.0.1:8081",
  },
  "missing-stock-update": {
    api: "http://demo-library-defect:8080",
    fixture: "http://127.0.0.1:8082",
  },
};
const projectFiles = new Set(JSON.parse(await readFile(join(root, "runner/templates/project-files.json"), "utf8")));
const redact = (text) =>
  [token, fixtureToken, password].reduce(
    (s, value) => s.replaceAll(value, "[redacted]"),
    String(text),
  );

async function api(path, body) {
  const res = await fetch(platform + path, {
    method: "POST",
    headers: { "Content-Type": "application/json", "X-Worker-Token": token },
    body: JSON.stringify(body),
    signal: AbortSignal.timeout(15000),
  });
  const text = await res.text();
  if (!res.ok)
    throw new Error(`Platform returned ${res.status}: ${text.slice(0, 300)}`);
  return text ? JSON.parse(text) : {};
}
function docker(args, timeout = 30000) {
  return new Promise((resolve, reject) => {
    const child = spawn("docker", args, { shell: false, windowsHide: true });
    let output = "",
      expired = false;
    const timer = setTimeout(() => {
      expired = true;
      child.kill();
    }, timeout);
    const capture = (data) => {
      output = (output + data).slice(-100000);
    };
    child.stdout.on("data", capture);
    child.stderr.on("data", capture);
    child.on("error", (error) => {
      clearTimeout(timer);
      reject(error);
    });
    child.on("close", (code) => {
      clearTimeout(timer);
      resolve({ code, output: redact(output), expired });
    });
  });
}
async function cleanup(job, report) {
  if (!/^[a-f0-9-]{36}$/.test(job.id) || !targets[job.target]) throw new Error("Invalid cleanup identity");
  const name=`tw-run-${job.id}`, volume=`tw-work-${job.id}`, target=targets[job.target];
  const removed = await docker(["rm", "-f", name]);
  const volumeRemoved = await docker(["volume", "rm", volume]);
  try {
    if ((removed.code !== 0 && !removed.output.includes("No such container")) ||
        (volumeRemoved.code !== 0 && !volumeRemoved.output.includes("no such volume")))
      throw new Error("Runner container or volume cleanup failed; inspect Docker before retrying.");
    const cleanup = await fetch(`${target.fixture}/fixtures/${job.id}`, {
      method: "DELETE",
      headers: { "X-Fixture-Token": fixtureToken },
      signal: AbortSignal.timeout(10000),
    });
    if (!cleanup.ok) throw new Error(`HTTP ${cleanup.status}`);
    report.cleanup = { status: "PASSED" };
  } catch (error) {
    report.testOutcome = report.status;
    report.status = "ERROR";
    report.cleanup = { status: "ERROR", message: redact(error.message) };
  }
  return report;
}
async function execute(job) {
  if (!/^[a-f0-9-]{36}$/.test(job.id) || !targets[job.target])
    throw new Error("Invalid execution identity");
  const target = targets[job.target];
  const image = "testweaver-tests:0.3";
  const name = `tw-run-${job.id}`,
    volume = `tw-work-${job.id}`;
  const temp = await mkdtemp(join(tmpdir(), "testweaver-"));
  let log = "",
    report = { status: "ERROR", message: "Execution did not start" };
  const run = async (args, timeout) => {
    const result = await docker(args, timeout);
    log = (log + result.output + "\n").slice(-100000);
    if (result.code !== 0)
      throw new Error(
        result.expired ? "Execution timed out" : "Docker command failed",
      );
    return result;
  };
  try {
    if (job.cleanupOnly) {
      report = { status: job.cleanupOnly, message: "Recovered an interrupted execution after its lease expired." };
    } else {
      for (const [path, text] of Object.entries(job.files)) {
        if (
          !projectFiles.has(path) ||
          typeof text !== "string" ||
          text.length > 250000
        )
          throw new Error("Unsupported generated project. Generate a new project with the current generator.");
        const dest = join(temp, "suite", ...path.split("/"));
        await mkdir(dirname(dest), { recursive: true });
        await writeFile(dest, text);
      }
      if (Object.keys(job.files).length !== projectFiles.size)
        throw new Error("Missing generated files");
      await run(["volume", "create", volume]);
      await run([
        "create",
        "--name",
        name,
        "--label",
        "testweaver.runner=true",
        "--label",
        `testweaver.job=${job.id}`,
        "--user",
        "1000:1000",
        "--read-only",
        "--cap-drop",
        "ALL",
        "--security-opt",
        "no-new-privileges",
        "--pids-limit",
        "128",
        "--memory",
        "768m",
        "--cpus",
        "1",
        "--network",
        "testweaver_demo",
        "--mount",
        `type=volume,src=${volume},dst=/work`,
        "--tmpfs",
        "/tmp:rw,nosuid,nodev,size=64m",
        "-e",
        `RUN_ID=${job.id}`,
        "-e",
        `API_BASE_URL=${target.api}`,
        "-e",
        "DB_JDBC_URL=jdbc:postgresql://demo-db:5432/demo_library",
        "-e",
        "DB_USER=library_assertions",
        "-e",
        `DB_PASSWORD=${password}`,
        image,
      ]);
      await run(["cp", join(temp, "suite") + "/.", `${name}:/work`]);
      let execution, cancelled = false;
      const running = docker(["start", "-a", name], 180000).then(result => { execution = result; return result; });
      while (!execution) {
        await Promise.race([running, new Promise(resolve => setTimeout(resolve, 2000))]);
        if (execution) break;
        const control = await api(`/api/worker/jobs/${job.id}/control`, { leaseToken: job.leaseToken });
        if (control.cancelRequested) {
          cancelled = true;
          await docker(["kill", name]);
          await running;
        }
      }
      log = (log + execution.output).slice(-100000);
      if (cancelled) {
        report = { status: "CANCELLED", message: "Execution cancelled by user." };
      } else if (execution.expired) {
        await docker(["kill", name]);
        report = {
          status: "TIMED_OUT",
          message: "Execution exceeded 180 seconds",
        };
      } else {
        const copy = await docker([
          "cp",
          `${name}:/work/target/results.json`,
          join(temp, "results.json"),
        ]);
        if (copy.code === 0) {
          const text = await readFile(join(temp, "results.json"), "utf8");
          if (text.length > 1000000)
            throw new Error("Report exceeded size limit");
          report = JSON.parse(text);
          if (
            report.runId !== job.id ||
            !["PASSED", "FAILED", "ERROR"].includes(report.status)
          )
            throw new Error("Invalid test report");
          if (execution.code !== 0 && report.status === "PASSED")
            report = {
              ...report,
              status: "ERROR",
              message: "Maven exited unsuccessfully",
            };
        } else
          report = {
            status: "ERROR",
            category: log.includes("COMPILATION ERROR")
              ? "COMPILE_ERROR"
              : "ENVIRONMENT_ERROR",
            message: "No test report was produced",
          };
      }
      const imageId = await docker([
        "image",
        "inspect",
        image,
        "--format",
        "{{.Id}}",
      ]);
      report.runnerImage = imageId.output.trim();
      report.inputHashes = Object.fromEntries(
        Object.entries(job.files).map(([path, text]) => [
          path,
          createHash("sha256").update(text).digest("hex"),
        ]),
      );
    }
  } catch (error) {
    report = { status: "ERROR", message: redact(error.message) };
  } finally {
    report = await cleanup(job, report);
    if (
      dirname(resolve(temp)) !== resolve(tmpdir()) ||
      !basename(temp).startsWith("testweaver-")
    )
      throw new Error("Unexpected temporary path");
    await rm(temp, { recursive: true, force: true });
  }
  report.target = job.target;
  report.generatorVersion = "library-java-v3";
  await api(`/api/worker/jobs/${job.id}/complete`, {
    leaseToken: job.leaseToken,
    report: JSON.parse(JSON.stringify(report, (_key, value) => typeof value === "string" ? redact(value) : value)),
    log: redact(log),
  });
  console.log(`${job.id} ${report.status}`);
}

async function checkEnvironment() {
  for (const args of [["image", "inspect", "testweaver-tests:0.3"], ["network", "inspect", "testweaver_demo"]]) {
    const result = await docker(args);
    if (result.code !== 0) throw new Error("Build the test image and start the Compose services before running the worker.");
  }
  for (const base of [platform, ...Object.values(targets).map(target => target.fixture)]) {
    const response = await fetch(base + "/actuator/health", {signal: AbortSignal.timeout(10000)});
    if (!response.ok) throw new Error("A required service is unhealthy: " + base);
  }
}
const resetIndex = process.argv.indexOf("--reset");
if (resetIndex !== -1) {
  const id = process.argv[resetIndex + 1];
  if (!/^[a-f0-9-]{36}$/.test(id ?? "")) throw new Error("Supply the completed execution job UUID after --reset.");
  const response = await fetch(`${platform}/api/jobs/${id}`, {signal: AbortSignal.timeout(10000)});
  if (!response.ok) throw new Error("Execution job not found.");
  const job = await response.json();
  if (job.kind !== "EXECUTION" || !["PASSED","FAILED","ERROR","CANCELLED","TIMED_OUT"].includes(job.status))
    throw new Error("Cancel or finish the execution before resetting its fixtures.");
  const result = await cleanup(job, {status: job.status});
  if (result.cleanup.status !== "PASSED") throw new Error(result.cleanup.message);
  console.log("PASS removed only this run's container, volume and library rows; job evidence retained");
  process.exit(0);
}
await checkEnvironment();
if (process.argv.includes("--check")) {
  console.log("PASS worker image, network and service health checks");
  process.exit(0);
}
console.log("TestWeaver worker ready");
const once = process.argv.includes("--once");
do {
  try {
    const job = await api("/api/worker/claim", {});
    if (job.id) await execute(job);
  } catch (error) {
    console.error(redact(error.message));
  }
  if (!once) await new Promise((resolve) => setTimeout(resolve, 2000));
} while (!once);
