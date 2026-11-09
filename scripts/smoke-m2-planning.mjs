import assert from "node:assert/strict";
import {randomUUID} from "node:crypto";
import {readFileSync,writeFileSync,mkdirSync} from "node:fs";
import {validateScenario} from "../contracts/validate.mjs";

const base="http://127.0.0.1:8080/api";
const project=`review-${randomUUID().slice(0,8)}`;
async function request(path,body,status=200) {
  const response=await fetch(base+path,{method:body===undefined?"GET":"POST",headers:{"Content-Type":"application/json"},body:body===undefined?undefined:JSON.stringify(body),signal:AbortSignal.timeout(30000)});
  const text=await response.text(); assert.equal(response.status,status,`${path}: ${text.slice(0,1200)}`); return text?JSON.parse(text):null;
}
const documents=[{name:"openapi.json",kind:"OPENAPI",body:readFileSync("fixtures/library-context/openapi.json","utf8")},{name:"business-rules.md",kind:"MARKDOWN",body:readFileSync("fixtures/library-context/business-rules.md","utf8")}];
const imported=await request(`/projects/${project}/imports`,{documents});
assert.equal(imported.importStatus,"READY");
const sourcePath=`/projects/${project}/snapshots/${imported.snapshotId}`;
const extracted=await request(`${sourcePath}/extract-fixture`,{});
assert.equal(extracted.mode,"FIXTURE_EXTRACTION");
const review=extracted.review;
const bad=structuredClone(review);
const dependency=bad.edges.find(edge=>edge.type==="REQUIRES");
bad.edges.push({...dependency,id:"cycle",from:dependency.to,to:dependency.from});
await request(`${sourcePath}/reviews`,bad,400);
await request(`${sourcePath}/reviews`,{...review,conflicts:["unresolved disagreement"]},400);
await request(`${sourcePath}/reviews`,{...review,sourceHash:"wrong"},409);
const approved=await request(`${sourcePath}/reviews`,review);
assert.equal(approved.reviewStatus,"APPROVED"); assert.equal(approved.importStatus,"READY");
await request(`${sourcePath}/reviews`,review,409);
const contextPath=`/projects/${project}/snapshots/${approved.snapshotId}`;
const graph=await request(`${contextPath}/graph`);
assert.ok(graph.nodes.every(node=>node.reviewStatus==="APPROVED"));
const context=await request(`${contextPath}/context/returnLoan`);
assert.equal(context.mode,"DOCUMENT_REVIEW"); assert.ok(context.prerequisites.length>0); assert.ok(context.rules.length>0); assert.ok(context["db-checks"].length>0);
await request(`/projects/other-project/snapshots/${approved.snapshotId}/context/returnLoan`,undefined,404);
const retry=await request(`/projects/${project}/reviews/${approved.snapshotId}/retry`,{});
assert.equal(retry.importStatus,"READY"); assert.deepEqual(await request(`${contextPath}/graph`),graph);
console.log("PASS source-backed review, cycle/conflict rejection, scoped retrieval and idempotent projection");

const planned=await request(`/projects/${project}/plans`,{snapshotId:approved.snapshotId,workflow:"library-cycle",provider:"fixture"});
assert.ok(planned.scenarioId,JSON.stringify(await request(`/jobs/${planned.jobId}`)));
const scenario=await request(`/scenarios/${planned.scenarioId}`);
assert.equal(validateScenario(scenario.body).valid,true);
assert.equal(scenario.body.projectId,project); assert.equal(scenario.body.contextSnapshotId,approved.snapshotId);
const planningJob=await request(`/jobs/${planned.jobId}`);
const metadataArtifact=planningJob.artifacts.find(artifact=>artifact.name==="provider.json");
const metadata=await (await fetch(`${base}/artifacts/${metadataArtifact.id}`)).json();
assert.equal(metadata.provider,"fixture"); assert.equal(metadata.liveCall,false); assert.ok(metadata.usedDependencies.includes("returnLoan>borrowBook"));
await request(`/scenarios/${scenario.id}/approve`,{contentHash:scenario.content_sha256});
await request(`/scenarios/${scenario.id}/revisions`,{contentHash:"stale",body:scenario.body},409);
const invalid=structuredClone(scenario.body); invalid.steps[0].body.name={fromVariable:"missing"};
await request(`/scenarios/${scenario.id}/revisions`,{contentHash:scenario.content_sha256,body:invalid},400);
const revised=await request(`/scenarios/${scenario.id}/revisions`,{contentHash:scenario.content_sha256,body:{...scenario.body,name:"Reviewed library workflow"}});
const next=await request(`/scenarios/${revised.scenarioId}`);
assert.equal(next.body.version,2); assert.equal(next.approved_at,null); assert.equal(next.body.approval.status,"DRAFT");
assert.equal(next.parent_id,scenario.id); assert.equal(next.root_id,scenario.root_id);
await request(`/scenarios/${scenario.id}/runs`,{target:"reference"},409);
await request(`/scenarios/${scenario.id}/approve`,{contentHash:scenario.content_sha256},409);
await request(`/scenarios/${next.id}/runs`,{target:"reference"},409);
await request(`/scenarios/${next.id}/approve`,{contentHash:next.content_sha256});
const generated=await request(`/scenarios/${next.id}/generate`,{});
const execution=await request(`/scenarios/${next.id}/runs`,{target:"reference"});
let result;
for(let attempt=0;attempt<150;attempt++) {
  result=await request(`/jobs/${execution.jobId}`);
  if(["PASSED","FAILED","ERROR","TIMED_OUT"].includes(result.status)) break;
  await new Promise(resolve=>setTimeout(resolve,2000));
}
assert.equal(result.status,"PASSED",JSON.stringify(result.result)); assert.equal(result.result.steps.length,17);
assert.equal(result.result.cleanup.status,"PASSED");
console.log("PASS fixture planning uses retrieved Neo4j context; edited v2 requires approval and executes 17 steps");

const changed=await request(`/projects/${project}/imports`,{documents});
assert.equal((await request(`/projects/${project}/context-state`)).active_snapshot_id,null);
await request(`/scenarios/${next.id}/runs`,{target:"reference"},409);
await request(`/projects/${project}/plans`,{snapshotId:approved.snapshotId,workflow:"library-cycle",provider:"fixture"},409);
await request(`${sourcePath}/reviews`,{...review,expectedActiveSnapshotId:approved.snapshotId},409);
assert.equal((await request(`${contextPath}/graph`)).nodes.length,graph.nodes.length);
console.log("PASS new source import invalidates planning/execution against old approval while preserving history");
mkdirSync(".artifacts",{recursive:true});
writeFileSync(".artifacts/m2-planning-smoke.json",JSON.stringify({checkedAt:new Date().toISOString(),project,imported,extraction:extracted.jobId,approved,planned,revised,generated,execution,changed,steps:17},null,2));
