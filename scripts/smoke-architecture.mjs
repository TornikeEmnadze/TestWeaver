import assert from "node:assert/strict";
import {randomUUID} from "node:crypto";
import {readFileSync,writeFileSync,mkdirSync} from "node:fs";

const project=`design-${randomUUID().slice(0,8)}`, base='http://127.0.0.1:8080/api';
async function request(path,body,status=200) {
  const response=await fetch(base+path,{method:body===undefined?'GET':'POST',headers:{'Content-Type':'application/json'},body:body===undefined?undefined:JSON.stringify(body),signal:AbortSignal.timeout(20000)});
  const text=await response.text(); assert.equal(response.status,status,text); return text?JSON.parse(text):null;
}
const design=readFileSync('fixtures/library-context/architecture-design.md','utf8');
const imported=await request(`/projects/${project}/imports`,{documents:[
  {name:'openapi.json',kind:'OPENAPI',body:readFileSync('fixtures/library-context/openapi.json','utf8')},
  {name:'architecture-design.md',kind:'MARKDOWN',body:design}
]});
const path=`/projects/${project}/snapshots/${imported.snapshotId}`;
const graph=await request(path+'/graph');
const document=graph.nodes.find(node=>node.name==='architecture-design.md'); assert.ok(document);
await request(path+'/context/importBook',undefined,404);
const review=(await request(path+'/review')).review;
const callLine=design.split('\n').findIndex(line=>line.startsWith('importBook calls'))+1;
const rollbackLine=design.split('\n').findIndex(line=>line.startsWith('Catalog timeouts'))+1;
const source=(id,line,statement)=>({id,statement,documentId:document.id,lineStart:line,lineEnd:line});
review.nodes=[{...source('catalog',callLine,'importBook calls the catalog HTTP service.'),kind:'ExternalService'},
  {...source('rollback',rollbackLine,'Catalog timeout returns 504 and leaves no book row.'),kind:'BusinessRule'},
  {...source('book-count-by-isbn',rollbackLine,'The approved named query verifies the absence of a book after catalog timeout.'),kind:'DbCheck'}];
review.edges=[{...source('catalog-call',callLine,'Book import depends on the external catalog call.'),type:'CALLS',from:'importBook',to:'catalog'},
  {...source('rollback-import',rollbackLine,'Timeout rollback applies to importBook.'),type:'APPLIES_TO',from:'rollback',to:'importBook'},
  {...source('rollback-check',rollbackLine,'Book count verifies the no-partial-row guarantee.'),type:'VERIFIED_BY',from:'rollback',to:'book-count-by-isbn'}];
const approved=await request(path+'/reviews',review);
assert.equal(approved.importStatus,'READY');
const context=await request(`/projects/${project}/snapshots/${approved.snapshotId}/context/importBook`);
assert.equal(context['external-calls'].length,1);
assert.ok(context['external-calls'][0].nodes.some(node=>node.kind==='ExternalService' && node.documentId===document.id));
assert.ok(context.rules.some(path=>path.nodes.some(node=>node.id==='rollback' && node.evidence.includes('504'))));
assert.equal(context['db-checks'].length,1);
await request(`/projects/another-project/snapshots/${approved.snapshotId}/context/importBook`,undefined,404);
mkdirSync('.artifacts',{recursive:true});
writeFileSync('.artifacts/architecture-smoke.json',JSON.stringify({checkedAt:new Date().toISOString(),project,imported,approved,context,mode:'MANUAL_ARCHITECTURE_REVIEW'},null,2));
console.log('PASS architecture source -> reviewed external call/rollback rule -> scoped Neo4j retrieval with provenance');
