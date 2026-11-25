import assert from "node:assert/strict";
import { createServer } from "node:http";
import { spawn, spawnSync } from "node:child_process";
import { readFileSync, writeFileSync, mkdirSync, existsSync } from "node:fs";
import { resolve } from "node:path";

const suite = resolve("services/platform/target/uploaded-api-project");
assert.ok(existsSync(resolve(suite, "pom.xml")), "Run UploadedApiIntegrationTest first to export the project.");
const env = Object.fromEntries(readFileSync(".env", "utf8").split(/\r?\n/).filter(line => /^[A-Z_]+=/.test(line)).map(line => [line.slice(0, line.indexOf("=")), line.slice(line.indexOf("=") + 1)]));
function sql(query) {
  const result = spawnSync("docker", ["compose", "exec", "-T", "demo-db", "psql", "-v", "ON_ERROR_STOP=1", "-U", "demo_library", "-d", "demo_library", "-tAc", query], { encoding: "utf8", windowsHide: true });
  assert.equal(result.status, 0, result.stderr);
  return result.stdout.trim();
}
assert.equal(sql("SELECT count(*) FROM pg_namespace WHERE nspname='tw_contract_demo'"), "0", "The test schema already exists. Inspect it before rerunning.");
sql("CREATE SCHEMA tw_contract_demo; CREATE TABLE tw_contract_demo.orders(id serial PRIMARY KEY, status text NOT NULL, payload jsonb NOT NULL); GRANT USAGE ON SCHEMA tw_contract_demo TO library_assertions; GRANT SELECT ON tw_contract_demo.orders TO library_assertions;");
let defect = false;
const server = createServer(async (request, response) => {
  try {
    const url = new URL(request.url, "http://localhost");
    const match = url.pathname.match(/^\/orders\/(\d+)$/);
    const chunks = [];
    for await (const chunk of request) chunks.push(chunk);
    const body = Buffer.concat(chunks).toString();
    let data;
    if (request.method === "POST" && url.pathname === "/orders") {
      assert.equal(request.headers["x-request-id"], "contract-test");
      const parsed = JSON.parse(body);
      assert.equal(parsed.customer.email, "reader@example.test");
      assert.equal(parsed.items[0].quantity, 2);
      const hex = Buffer.from(body).toString("hex");
      const id = Number(sql(`INSERT INTO tw_contract_demo.orders(status,payload) VALUES ('PENDING',convert_from(decode('${hex}','hex'),'UTF8')::jsonb) RETURNING id`).split("\n")[0]);
      data = { id, status: "PENDING" };
      response.statusCode = 201;
    } else if (match) {
      const id = Number(match[1]);
      if (request.method === "DELETE") {
        sql(`DELETE FROM tw_contract_demo.orders WHERE id=${id}`);
        response.writeHead(204).end();
        return;
      }
      if (request.method === "PATCH") {
        assert.equal(JSON.parse(body).status, "DISPATCHED");
        if (!defect) sql(`UPDATE tw_contract_demo.orders SET status='DISPATCHED' WHERE id=${id}`);
      } else {
        assert.equal(request.method, "GET");
        assert.deepEqual(url.searchParams.getAll("expand"), ["items", "customer"]);
        assert.match(request.headers.cookie, /session=demo/);
      }
      const row = JSON.parse(sql(`SELECT json_build_object('id',id,'status',status,'payload',payload) FROM tw_contract_demo.orders WHERE id=${id}`));
      data = { id: row.id, status: defect && request.method === "PATCH" ? "DISPATCHED" : row.status, ...row.payload };
    } else throw new Error("Unexpected contract request");
    response.setHeader("Content-Type", "application/json");
    response.end(JSON.stringify(data));
  } catch (error) {
    response.writeHead(500, { "Content-Type": "application/json" }).end(JSON.stringify({ error: error.message }));
  }
});

async function run() {
  const port = server.address().port;
  const args = ["run", "--rm", "--user", "0", "--mount", `type=bind,source=${suite},target=/work`,
    "-e", `TEST_BASE_URL=http://host.docker.internal:${port}`, "-e", "TEST_DB_URL=jdbc:postgresql://host.docker.internal:5434/demo_library",
    "-e", "TEST_DB_USER=library_assertions", "-e", "TEST_DB_PASSWORD", "testweaver-tests:0.3",
    "mvn", "-B", "-ntp", "-o", "-Dmaven.repo.local=/opt/maven-repository", "test"];
  const child = spawn("docker", args, { windowsHide: true, env: { ...process.env, TEST_DB_PASSWORD: env.ASSERTION_DB_PASSWORD }, stdio: ["ignore", "pipe", "pipe"] });
  let output = "";
  child.stdout.on("data", bytes => { output += bytes; });
  child.stderr.on("data", bytes => { output += bytes; });
  const code = await new Promise((resolve, reject) => { child.on("error", reject); child.on("exit", resolve); });
  const reportPath = resolve(suite, "target/results.json");
  assert.ok(existsSync(reportPath), output);
  const report = JSON.parse(readFileSync(reportPath, "utf8"));
  if (!defect) assert.equal(code, 0, output);
  else assert.notEqual(code, 0, output);
  return report;
}
const results = [];
try {
  await new Promise(resolve => server.listen(0, "0.0.0.0", resolve));
  const reference = await run();
  assert.equal(reference.status, "PASSED");
  assert.equal(reference.steps.length, 7);
  results.push({ mode: "reference", report: reference });
  defect = true;
  const broken = await run();
  assert.equal(broken.status, "FAILED");
  assert.equal(broken.steps.find(step => step.id === "stored-dispatch").status, "FAILED");
  results.push({ mode: "missing-dispatch-update", report: broken });
  mkdirSync(".artifacts", { recursive: true });
  writeFileSync(".artifacts/uploaded-api-smoke.json", JSON.stringify({ provider: "authored-regression", liveAi: false, checkedAt: new Date().toISOString(), results }, null, 2));
  console.log("PASS exported order suite: seven reference steps passed; persisted dispatch defect detected; no AI call.");
} finally {
  await new Promise(resolve => server.close(resolve));
  sql("DROP SCHEMA tw_contract_demo CASCADE");
}
