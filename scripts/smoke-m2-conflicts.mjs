import assert from "node:assert/strict";
import {randomUUID} from "node:crypto";
import {readFileSync,writeFileSync,mkdirSync} from "node:fs";

const base="http://127.0.0.1:8080/api", project=`conflicts-${randomUUID().slice(0,8)}`;
async function request(path,body,status=200) {
  const response=await fetch(base+path,{method:body===undefined?"GET":"POST",headers:{"Content-Type":"application/json"},body:body===undefined?undefined:JSON.stringify(body),signal:AbortSignal.timeout(20000)});
  const text=await response.text(); assert.equal(response.status,status,`${path}: ${text}`); return text?JSON.parse(text):null;
}
const cutoff=new Date().toISOString();
const page=await request(`/jobs?createdBefore=${cutoff}`);
assert.ok(page.length<=100);
const next=await request(`/jobs?offset=100&createdBefore=${cutoff}`);
assert.equal(new Set([...page,...next].map(job=>job.id)).size,page.length+next.length);
await request('/jobs?offset=-1',undefined,400);
await request('/jobs?createdBefore=invalid',undefined,400);

const imported=await request(`/projects/${project}/imports`,{documents:[
  {name:"openapi.json",kind:"OPENAPI",body:readFileSync("fixtures/library-context/openapi.json","utf8")},
  {name:"conflicting-policy.md",kind:"MARKDOWN",body:"First borrow decreases stock by one.\nFirst borrow leaves stock unchanged.\nBorrow requires an imported book.\nBook-by-id checks inventory."}
]});
const path=`/projects/${project}/snapshots/${imported.snapshotId}`;
const graph=await request(path+'/graph');
const source=graph.nodes.find(node=>node.kind==='SourceDocumentVersion' && node.name==='conflicting-policy.md');
assert.ok(source);
const review=(await request(path+'/review')).review;
const fact=(id,line,kind='BusinessRule')=>({id,kind,statement:`Synthetic review of line ${line}.`,documentId:source.id,lineStart:line,lineEnd:line});
review.nodes=[{...fact('decrement',1),claim:{subject:'stock',predicate:'change',condition:'first borrow',value:'-1'}},
  {...fact('unchanged',2),claim:{subject:'stock',predicate:'change',condition:'first borrow',value:'0'}}];
const rejected=await request(path+'/reviews',review,400); assert.match(rejected.message,/Contradictory claims/);
review.nodes=[fact('bookId',3,'Value')];
review.edges=['importBook','createMember'].map((from,i)=>{const {kind,...evidence}=fact(`producer-${i}`,3);return {...evidence,type:'PRODUCES',from,to:'bookId'};});
assert.match((await request(path+'/reviews',review,400)).message,/Ambiguous producer/);
review.nodes=[fact('decrement',1),fact('book-by-id',4,'DbCheck')];
review.edges=[['requires','REQUIRES','borrowBook','importBook',3],['applies','APPLIES_TO','decrement','borrowBook',1],['verifies','VERIFIED_BY','decrement','book-by-id',4]].map(([id,type,from,to,line])=>{const {kind,...evidence}=fact(id,line);return {...evidence,type,from,to};});
const approved=await request(path+'/reviews',review);
assert.equal(approved.importStatus,'READY');
const context=await request(`/projects/${project}/snapshots/${approved.snapshotId}/context/borrowBook`);
assert.ok(context.prerequisites.length); assert.ok(context['db-checks'].length);
assert.deepEqual(await request(`/jobs?createdBefore=${cutoff}`),page,"New jobs must not shift the earlier history cutoff.");
mkdirSync('.artifacts',{recursive:true});
writeFileSync('.artifacts/m2-conflicts-smoke.json',JSON.stringify({checkedAt:new Date().toISOString(),project,imported,approved,conflict:rejected.message,pages:[page.length,next.length]},null,2));
console.log('PASS semantic conflict and ambiguous producer rejection, reviewed Neo4j retrieval, paginated history and stable cutoff');
