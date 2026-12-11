import test from "node:test";
import assert from "node:assert/strict";
import { readProjection, mergeProjection, stale, weekStart, commandDraft, PROJECTION_SCHEMA, LOCAL_AUDIENCE } from "../.test-dist/services/projectProjection.js";
import { EXAMPLES, DEMO_AS_OF } from "../.test-dist/services/projectExamples.js";
import { inspectPage, localGlass } from "../.test-dist/pages/projectDesk.js";
const copy=()=>JSON.parse(JSON.stringify(EXAMPLES[0]));
const payload=(rows,more={})=>JSON.stringify({schema:PROJECTION_SCHEMA,audience:LOCAL_AUDIENCE,projects:rows,...more});
const read=(rows)=>readProjection(payload(rows),DEMO_AS_OF);
test("versioned projection is explicitly local, bounded and redacted",()=>{
 assert.equal(read([copy()]).length,1);assert.throws(()=>readProjection(payload([copy()],{audience:"share"}),DEMO_AS_OF),/local Glass/);
 assert.throws(()=>read([{...copy(),messages:["private"]}]),/Unsupported/);assert.throws(()=>read([{...copy(),pageId:"https://invalid/#token"}]),/Notebook/);
 assert.throws(()=>read(Array.from({length:33},copy)),/32 projects/);assert.throws(()=>read([copy(),copy()]),/Duplicate/);assert.throws(()=>readProjection("x".repeat(65537)),/64 KiB/);
});
test("timestamp, route and current scope never pretend to be authority",()=>{
 assert.throws(()=>read([{...copy(),nextAt:"2026-02-31T10:00:00Z"}]),/real UTC/);assert.throws(()=>read([{...copy(),workerRef:null}]),/exact resume/);
 assert.throws(()=>read([{...copy(),observedAt:"2027-01-01T10:00:00Z"}]),/future/);
 assert.match(commandDraft(copy()),/exact worker studio-visual-03/);assert.match(commandDraft(EXAMPLES[2]),/new, bounded start/);assert.match(commandDraft(EXAMPLES[3]),/no new run/);
});
test("merge is idempotent and failed updates never replace the prior snapshot",()=>{
 const a=read([copy()]);assert.deepEqual(mergeProjection(a,read([copy()])),a);
 assert.throws(()=>mergeProjection(a,read([{...copy(),revision:3}])),/Older/);
 assert.throws(()=>mergeProjection(a,read([{...copy(),checkpoint:"An unseen change."}])),/Conflicting/);
 assert.throws(()=>mergeProjection(a,read([{...copy(),revision:5,observedAt:"2026-12-10T16:10:00Z"}])),/Older/);assert.equal(a[0].revision,4);
 assert.equal(mergeProjection(a,read([{...copy(),revision:5,state:"stop-requested"}]))[0].state,"stop-requested");
 assert.notEqual("stop-requested","stopped");
});
test("week is Monday-based UTC, stale signals are observed not scheduled",()=>{
 assert.equal(new Date(weekStart(Date.parse("2026-12-13T23:59:59Z"))).toISOString(),"2026-12-07T00:00:00.000Z");
 assert.equal(stale(EXAMPLES[1],DEMO_AS_OF),true);assert.equal(stale(EXAMPLES[0],DEMO_AS_OF),false);
 assert.equal(EXAMPLES[2].state,"planned");assert.equal(EXAMPLES[3].nextAt,null);
});
test("page availability requests only the specific scoped version, and denies missing or archived",async()=>{
 const id="pg_aabb1122";const paths=[];const reply=v=>({client:{get:async p=>{paths.push(p);return v;}}});
 assert.equal(await inspectPage(reply({version:2,archivedAt:null}),id),"available");
 assert.equal(await inspectPage(reply({version:2,archivedAt:17}),id),"missing");
 assert.equal(await inspectPage(reply({}),id),"missing");
 for(const [code,out] of [[404,"missing"],[403,"unavailable"],[502,"unavailable"]]){
 assert.equal(await inspectPage({client:{get:async()=>{throw {status:code};}}},id),out);}
 assert.deepEqual(paths,Array(3).fill("/v1/cc/pages/pg_aabb1122/version"));
});
test("project imports have a local-PC-only host boundary",()=>{
 for(const hostname of ["localhost","127.0.0.1","[::1]"])assert.equal(localGlass({protocol:"http:",hostname}),true);
 for(const hostname of ["example.com","localhost.invalid","192.168.1.30"])assert.equal(localGlass({protocol:"https:",hostname}),false);
 assert.equal(localGlass({protocol:"file:",hostname:""}),false);
});
