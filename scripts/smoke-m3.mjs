import assert from "node:assert/strict";
import { spawn, spawnSync } from "node:child_process";
import { readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { randomUUID } from "node:crypto";
const env=Object.fromEntries(readFileSync(".env","utf8").split(/\r?\n/).filter(line=>/^[A-Z_]+=/.test(line)).map(line=>[line.slice(0,line.indexOf("=")),line.slice(line.indexOf("=")+1)]));
const base="http://127.0.0.1:8080/api", results=[], checks=[];
const pause=ms=>new Promise(resolve=>setTimeout(resolve,ms));
async function api(path,body,status=200,worker=false) {
  const response=await fetch(base+path,{method:body===undefined?"GET":"POST",headers:{"Content-Type":"application/json",...(worker?{"X-Worker-Token":env.WORKER_TOKEN}:{})},body:body===undefined?undefined:JSON.stringify(body),signal:AbortSignal.timeout(20000)});
  assert.equal(response.status,status,`${path}: unexpected HTTP status`);
  const text=await response.text(); return text?JSON.parse(text):null;
}
function docker(args) {
  const result=spawnSync("docker",args,{encoding:"utf8",windowsHide:true,timeout:30000});
  assert.equal(result.status,0,result.stderr); return result.stdout.trim();
}
const sql=(service,database,text)=>docker(["compose","exec","-T",service,"psql","-v","ON_ERROR_STOP=1","-U",database,"-d",database,"-tAc",text]);
function worker() {
  const child=spawn(process.execPath,["runner/worker.mjs","--once"],{windowsHide:true,stdio:["ignore","ignore","inherit"]});
  const done=new Promise((resolve,reject)=>{child.on("error",reject); child.on("exit",code=>code===0?resolve():reject(new Error("Worker exited unsuccessfully")));});
  return {child,done};
}
async function prepared(workflow) {
  const prepared=await api("/library/scenarios",{workflow});
  const scenario=await api(`/scenarios/${prepared.scenarioId}`);
  await api(`/scenarios/${prepared.scenarioId}/approve`,{contentHash:scenario.content_sha256});
  return prepared.scenarioId;
}
async function waitFor(check,message) {
  for(let i=0;i<100;i++) {if(await check())return; await pause(200);}
  throw new Error(message);
}
function clean(id) {
  assert.equal(docker(["ps","-aq","--filter",`name=^/tw-run-${id}$`]),"");
  assert.equal(docker(["volume","ls","-q","--filter",`name=^tw-work-${id}$`]),"");
  assert.equal(sql("demo-db","demo_library",`SELECT (SELECT count(*) FROM members WHERE run_id='${id}')+(SELECT count(*) FROM books WHERE run_id='${id}')+(SELECT count(*) FROM loans WHERE run_id='${id}');`),"0");
}
async function execute(scenario,target,expected) {
  const queued=await api(`/scenarios/${scenario}/runs`,{target});
  await worker().done;
  const job=await api(`/jobs/${queued.jobId}`);
  assert.equal(job.status,expected,`Execution ${job.id}`); assert.equal(job.result.cleanup.status,"PASSED"); clean(job.id);
  const summary=await api(`/jobs/${job.id}/report`);
  assert.equal(summary.status,expected); assert.equal(summary.steps.length,job.result.steps?.length ?? 0);
  for(const step of summary.steps) for(const field of ["request","response","expected","actual","assertedActual","message"]) assert.equal(Object.hasOwn(step,field),false);
  for(const secret of [env.WORKER_TOKEN,env.DEMO_FIXTURE_TOKEN,env.ASSERTION_DB_PASSWORD]) assert.equal(JSON.stringify(job.result).includes(secret),false);
  results.push({id:job.id,workflow:job.workflow,status:job.status,steps:job.result.steps?.length ?? 0});
  console.log(`PASS ${job.workflow} ${target}: ${job.status}, ${job.result.steps?.length ?? 0} steps; cleanup and summary verified`);
  return job;
}
assert.equal(sql("platform-db","testweaver","SELECT count(*) FROM job WHERE kind='EXECUTION' AND status IN ('QUEUED','RUNNING');"),"0","Finish existing executions and stop other workers before this check.");
const cycle=await prepared("library-cycle"), timeout=await prepared("vendor-timeout"), catalog=await prepared("catalog-errors");
if (!process.argv.includes("--faults")) {
await execute(cycle,"reference","PASSED");
await execute(cycle,"missing-stock-update","FAILED");
await execute(timeout,"reference","PASSED");
await execute(catalog,"reference","PASSED");
await execute(cycle,"reference","PASSED");
}
if (!process.argv.includes("--demo")) {
  async function revised(change) {
    const id=await prepared("library-cycle");
    const original=await api(`/scenarios/${id}`);
    change(original.body);
    const revision=await api(`/scenarios/${id}/revisions`,{contentHash:original.content_sha256,body:original.body});
    const draft=await api(`/scenarios/${revision.scenarioId}`);
    await api(`/scenarios/${revision.scenarioId}/approve`,{contentHash:draft.content_sha256});
    return revision.scenarioId;
  }
  const invalid=await revised(body=>{body.name="Compilation fault injection"; body.steps[0].body.name={valueType:"integer",literal:7};});
  const compilation=await execute(invalid,"reference","ERROR");
  assert.equal(compilation.result.category,"COMPILE_ERROR");
  const pollingScenario=async expected=>revised(body=>{
    body.name="Polling development check";
    const imported=body.steps.find(step=>step.id==="import"); imported.dependsOn=[];
    const poll=body.steps.find(step=>step.id==="initial-stock");
    Object.assign(poll,{dependsOn:["import"],type:"poll",intervalMs:200,timeoutMs:30000,maxAttempts:expected===0?100:3});
    poll.check.assertion.expected.literal=expected; body.steps=[imported,poll];
  });
  const exhausted=await execute(await pollingScenario(2),"reference","FAILED");
  assert.equal(exhausted.result.steps[1].attempts,3);
  const delayed=await api(`/scenarios/${await pollingScenario(0)}/runs`,{target:"reference"});
  const delayedWorker=worker();
  try {
    await waitFor(()=>sql("demo-db","demo_library",`SELECT count(*) FROM books WHERE run_id='${delayed.jobId}';`)==="1","Polling fixture did not appear");
    await waitFor(()=>spawnSync("docker",["exec",`tw-run-${delayed.jobId}`,"test","-f","/work/target/results.json"],{windowsHide:true,stdio:"ignore",timeout:10000}).status===0,"Import step did not finish");
    await pause(5000);
    sql("demo-db","demo_library",`UPDATE books SET available_copies=0 WHERE run_id='${delayed.jobId}';`);
    await delayedWorker.done;
    const result=await api(`/jobs/${delayed.jobId}`);
    assert.equal(result.status,"PASSED"); assert.ok(result.result.steps[1].attempts>1); clean(delayed.jobId);
    checks.push({case:"delayed-poll",id:delayed.jobId,status:result.status,attempts:result.result.steps[1].attempts});
  } finally { if(delayedWorker.child.exitCode===null) delayedWorker.child.kill(); }
  console.log("PASS compilation classification, polling retries and exhaustion (explicit fault injections)");
  const queued=await api(`/scenarios/${cycle}/runs`,{target:"reference"});
  await api(`/jobs/${queued.jobId}/cancel`,{});
  assert.equal((await api(`/jobs/${queued.jobId}`)).status,"CANCELLED");
  await api(`/jobs/${queued.jobId}/cancel`,{});
  clean(queued.jobId); checks.push({case:"queued-cancellation",id:queued.jobId,status:"CANCELLED"}); console.log("PASS queued cancellation is idempotent");
  const active=await api(`/scenarios/${cycle}/runs`,{target:"reference"});
  const runner=worker();
  try {
    await waitFor(()=>docker(["ps","-q","--filter",`name=^/tw-run-${active.jobId}$`])!=="","Execution did not start");
    await api(`/jobs/${active.jobId}/cancel`,{});
    await runner.done;
    const result=await api(`/jobs/${active.jobId}`);
    assert.equal(result.status,"CANCELLED"); assert.equal(result.result.cleanup.status,"PASSED"); clean(active.jobId);
    checks.push({case:"running-cancellation",id:active.jobId,status:result.status});
  } finally { if(runner.child.exitCode===null) runner.child.kill(); }
  console.log("PASS running cancellation stops container and cleans data");
  const interrupted=await api(`/scenarios/${cycle}/runs`,{target:"reference"});
  const claim=await api("/worker/claim",{},200,true);
  assert.equal(claim.id,interrupted.jobId);
  const id=claim.id;
  const member=await fetch("http://127.0.0.1:8081/members",{method:"POST",headers:{"Content-Type":"application/json","X-Test-Run-Id":id},body:JSON.stringify({name:"Interrupted run fixture"})});
  assert.equal(member.status,201);
  docker(["volume","create",`tw-work-${id}`]);
  docker(["run","-d","--name",`tw-run-${id}`,"--network","testweaver_demo","--mount",`type=volume,src=tw-work-${id},dst=/work`,"testweaver-tests:0.3","sleep","300"]);
  sql("platform-db","testweaver",`UPDATE job SET lease_until=now()-interval '1 second' WHERE id='${id}' AND status='RUNNING';`);
  await worker().done;
  assert.equal((await api(`/jobs/${id}`)).status,"TIMED_OUT"); clean(id);
  checks.push({case:"expired-lease-recovery",id,status:"TIMED_OUT"});
  await api(`/worker/jobs/${id}/complete`,{leaseToken:claim.leaseToken,report:{status:"PASSED"},log:""},409,true);
  await api(`/worker/jobs/${id}/control`,{leaseToken:randomUUID()},409,true);
  console.log("PASS expired-lease recovery removes orphan container, volume and rows; stale completion rejected");
  const hung=await api(`/scenarios/${timeout}/runs`,{target:"reference"});
  const timedWorker=worker();
  try {
    await waitFor(()=>docker(["ps","-q","--filter",`name=^/tw-run-${hung.jobId}$`])!=="","Deadline test did not start");
    docker(["pause",`tw-run-${hung.jobId}`]);
    await timedWorker.done;
    const result=await api(`/jobs/${hung.jobId}`);
    assert.equal(result.status,"TIMED_OUT"); assert.equal(result.result.cleanup.status,"PASSED"); clean(hung.jobId);
    checks.push({case:"execution-deadline",id:hung.jobId,status:result.status});
  } finally { if(timedWorker.child.exitCode===null) timedWorker.child.kill(); }
  console.log("PASS actual 180-second execution deadline and cleanup");
}
mkdirSync(".artifacts",{recursive:true});
writeFileSync(".artifacts/m3-smoke-results.json",JSON.stringify({checkedAt:new Date().toISOString(),mode:process.argv.includes("--demo")?"demo":process.argv.includes("--faults")?"faults":"integration",results,checks},null,2));
console.log("Milestone 3 checks passed. No AI calls made.");
