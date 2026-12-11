/** Owner-selected redacted project snapshots. No external transport, authority or execution. */
export const PROJECTION_SCHEMA = "cyclone-projects/1";
export const LOCAL_AUDIENCE = "this-owners-local-glass";
export const PAGE_KEY = /^pg_[A-Za-z0-9_-]{8,40}$/;
const ID = /^[a-zA-Z0-9][a-zA-Z0-9_-]{1,63}$/;
export const STATES = ["needs-owner","in-progress","planned","complete","blocked","stop-requested","stopped","unknown"] as const;
export type State = typeof STATES[number];
export const labels: Record<State,string> = {"needs-owner":"Needs you","in-progress":"In progress",planned:"Planned",complete:"Complete",blocked:"Blocked","stop-requested":"Stop requested",stopped:"Stopped",unknown:"Unknown"};
export interface Outcome { title:string; kind:"render"|"patch"|"note"|"report"; at:string; note:string }
export interface Project {
 id:string; revision:number; title:string; workspace:string; phase:string; worker:string; workerRef:string|null;
 route:"resume"|"start"|"track"; state:State; source:"owner-note"|"dot-relay"; observedAt:string; checkpoint:string;
 need:string|null; nextAt:string|null; pageId:string|null; outcomes:Outcome[];
}
type Obj=Record<string,unknown>;
function object(v:unknown,keys:readonly string[]):Obj {
 if(!v || typeof v!=="object" || Array.isArray(v)) throw Error("Expected an object.");
 const o=v as Obj;if(Object.keys(o).some(k=>!keys.includes(k)))throw Error("Unsupported field. Only a redacted project summary is accepted.");return o;
}
function str(v:unknown,max:number):string { if(typeof v!=="string"||!v.trim()||v.length>max||/[\u0000-\u001f\u007f]/.test(v))throw Error("Invalid label or observation.");return v.trim(); }
function opt(v:unknown,max:number):string|null {return v===null?null:str(v,max);}
function which<T extends string>(v:unknown,opts:readonly T[]):T{if(!opts.includes(v as T))throw Error("Unknown snapshot value.");return v as T;}
function stamp(v:unknown):string {const s=str(v,35);
 if(!/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d{1,3})?Z$/.test(s)||!Number.isFinite(Date.parse(s))||new Date(Date.parse(s)).toISOString().slice(0,19)!==s.slice(0,19))throw Error("Supply a real UTC ISO timestamp ending in Z.");return new Date(s).toISOString();}
function normalized(v:unknown,now:number):Project {
 const o=object(v,["id","revision","title","workspace","phase","worker","workerRef","route","state","source","observedAt","checkpoint","need","nextAt","pageId","outcomes"]);
 const id=str(o.id,64);if(!ID.test(id)||!Number.isSafeInteger(o.revision)||(o.revision as number)<1)throw Error("Invalid project ID or revision.");
 const pageId=opt(o.pageId,43);if(pageId&&!PAGE_KEY.test(pageId))throw Error("Invalid Notebook page ID. Do not include an address or token.");
 const workerRef=opt(o.workerRef,64);if(workerRef&&!ID.test(workerRef))throw Error("Invalid worker alias.");
 const route=which(o.route,["start","resume","track"] as const);if(route==="resume"&&!workerRef)throw Error("An exact resume request needs a worker alias.");
 const observedAt=stamp(o.observedAt);if(Date.parse(observedAt)>now+60000)throw Error("The observation is in the future.");
 if(!Array.isArray(o.outcomes)||o.outcomes.length>8)throw Error("Use at most eight redacted results.");
 const outcomes=o.outcomes.map(v=>{const r=object(v,["title","kind","at","note"]);const at=stamp(r.at);if(Date.parse(at)>Date.parse(observedAt))throw Error("An outcome postdates the observation.");
 return {title:str(r.title,90),kind:which(r.kind,["render","patch","note","report"] as const),at,note:str(r.note,260)};}).sort((a,b)=>b.at.localeCompare(a.at));
 return {id,revision:o.revision as number,title:str(o.title,80),workspace:str(o.workspace,70),phase:str(o.phase,50),worker:str(o.worker,65),workerRef,route,state:which(o.state,STATES),source:which(o.source,["owner-note","dot-relay"] as const),observedAt,checkpoint:str(o.checkpoint,230),need:opt(o.need,170),nextAt:o.nextAt===null?null:stamp(o.nextAt),pageId,outcomes};
}
export function readProjection(raw:string, now=Date.now()):Project[]{
 if(raw.length>65536)throw Error("Snapshot exceeds 64 KiB.");const e=object(JSON.parse(raw),["schema","audience","projects"]);
 if(e.schema!==PROJECTION_SCHEMA||e.audience!==LOCAL_AUDIENCE)throw Error("Not a snapshot explicitly prepared for this owner's local Glass.");
 if(!Array.isArray(e.projects)||!e.projects.length||e.projects.length>32)throw Error("Choose one to 32 projects.");
 const rows=e.projects.map(p=>normalized(p,now));if(new Set(rows.map(p=>p.id)).size!==rows.length)throw Error("Duplicate project IDs.");return rows;
}
export function mergeProjection(old:Project[],updates:Project[]):Project[]{
 const m=new Map(old.map(p=>[p.id,p]));
 for(const p of updates){const a=m.get(p.id);if(a){
 if(p.revision<a.revision|| (p.revision>a.revision&&p.observedAt<a.observedAt))throw Error("Older revision or observation. The current snapshot is unchanged.");
 if(p.revision===a.revision&&JSON.stringify(a)!==JSON.stringify(p))throw Error("Conflicting copies of the same revision. The current snapshot is unchanged.");
 if(p.revision===a.revision)continue;}m.set(p.id,p);}
 if(m.size>40)throw Error("This session can show up to 40 projects.");return [...m.values()];
}
export const stale=(p:Project,now:number)=>now-Date.parse(p.observedAt)>=24*60*60*1000;
export const sourceLabel=(p:Project)=>p.source==="dot-relay"?"Dot relay":"Owner note";
export const dateLabel=(x:string,withTime=false)=>new Intl.DateTimeFormat("en-GB",{timeZone:"UTC",day:"numeric",month:"short",...(withTime?{hour:"2-digit",minute:"2-digit",hour12:false}:{})}).format(new Date(x));
export function weekStart(ms:number){const d=new Date(ms);return Date.UTC(d.getUTCFullYear(),d.getUTCMonth(),d.getUTCDate()-(d.getUTCDay()+6)%7);}
export const DAY=86400000;
export function commandDraft(p:Project):string {
 if(p.route==="resume")return "Please check whether the exact worker "+p.workerRef+" in "+p.workspace+" is still eligible for "+p.title+". If not, stop and tell me; do not start a replacement.";
 if(p.route==="start")return "Please review a new, bounded start for "+p.title+" in "+p.workspace+". This draft is not approval to dispatch.";
 return "Please check the present status of "+p.title+" in "+p.workspace+"; no new run or replacement.";
}
