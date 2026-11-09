import assert from "node:assert/strict";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { randomUUID, createHash } from "node:crypto";

const [rulesPath, project = `extraction-${randomUUID().slice(0,8)}`] = process.argv.slice(2);
if (!rulesPath) throw new Error("Usage: node scripts/extract-live.mjs <rules.md> [project]");
const base="http://127.0.0.1:8080/api";
async function request(path,body) {
  const response=await fetch(base+path,{method:body===undefined?"GET":"POST",headers:{"Content-Type":"application/json"},body:body===undefined?undefined:JSON.stringify(body),signal:AbortSignal.timeout(110000)});
  const result=await response.json(); assert.equal(response.status,200,JSON.stringify(result)); return result;
}
const imported=await request(`/projects/${project}/imports`,{documents:[
  {name:"openapi.json",kind:"OPENAPI",body:readFileSync("fixtures/library-context/openapi.json","utf8")},
  {name:"requirements.md",kind:"MARKDOWN",body:readFileSync(rulesPath,"utf8")}
]});
assert.equal(imported.importStatus,"READY");
const result=await request(`/projects/${project}/snapshots/${imported.snapshotId}/extract`,{});
const job=await request(`/jobs/${result.jobId}`);
const directory=`.artifacts/extraction-${result.jobId}`;
mkdirSync(directory,{recursive:true});
writeFileSync(`${directory}/job.json`,JSON.stringify(job,null,2));
writeFileSync(`${directory}/request-result.json`,JSON.stringify({project,imported,...result},null,2));
for (const artifact of job.artifacts) {
  assert.match(artifact.name,/^[a-z0-9.-]+$/i);
  const response=await fetch(`${base}/artifacts/${artifact.id}`); assert.equal(response.status,200);
  const bytes=Buffer.from(await response.arrayBuffer());
  assert.equal(createHash("sha256").update(bytes).digest("hex"),artifact.sha256);
  writeFileSync(`${directory}/${artifact.name}`,bytes);
}
console.log(JSON.stringify({project,snapshot:imported.snapshotId,jobId:job.id,status:job.status,result:job.result,directory},null,2));
if (job.status!=="PASSED") process.exitCode=1;
