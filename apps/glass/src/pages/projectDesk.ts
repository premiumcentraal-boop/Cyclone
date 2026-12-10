/** Read-only, local projection inside Runs. The exact personal Dot remains the command surface. */
import type { GlassContext } from "../app.js";
import { routeHref } from "../core/router.js";
import { pagesApi } from "../services/pages.js";
import { commandDraft, dateLabel, DAY, labels, mergeProjection, readProjection, sourceLabel, stale, weekStart, type Project } from "../services/projectProjection.js";
import { DEMO_AS_OF, EXAMPLES } from "../services/projectExamples.js";
import { el, button } from "../ui/dom.js";
import { icon, type IconName } from "../ui/icons.js";

type Tab="Focus"|"Week"|"Projects";
type Session={ rows:Project[]; sample:boolean; tab:Tab; selected:string|null; query:string; filter:string; offset:number };
const sessions=new WeakMap<object,Session>();       // Never in browser storage, logs, URLs, or another client.
const start=():Session=>({rows:[],sample:false,tab:"Focus",selected:null,query:"",filter:"all",offset:0});
export type PageCheck="available"|"missing"|"unavailable";
export async function inspectPage(ctx:Pick<GlassContext,"client">,id:string):Promise<PageCheck>{
 try{const p=await pagesApi.version(ctx.client,id);return Number.isSafeInteger(p.version)&&p.version>0&&p.archivedAt===null?"available":"missing";}
 catch(e){const err=e as {status?:number;code?:string;message?:string};const n=err.status;return n===404||n===410||(n===400&&err.code==="INVALID_REQUEST"&&err.message==="No such page.")?"missing":"unavailable";}
}
export function localGlass(l:Pick<Location,"protocol"|"hostname">|undefined):boolean{
 return !!l&&(l.protocol==="http:"||l.protocol==="https:")&&["localhost","127.0.0.1","[::1]","::1"].includes(l.hostname);
}
const c=(tag:"div"|"span"|"p"|"h2"|"h3"|"h4"|"section"|"aside"|"small",name:string,value?:string)=>el(tag,"pd-"+name,value);
function act(label:string,fn:()=>void,cls="secondary",glyph?:IconName){const b=button("","pd-button pd-"+cls);if(glyph)b.append(icon(glyph));b.append(el("span",undefined,label));b.addEventListener("click",fn);return b;}
function resultGlyph(k:string):IconName{return k==="patch"?"layers":k==="render"?"phone":"book";}
function kindTag(p:Project,now:number){const box=c("div","tags");box.append(c("span","state pd-state-"+p.state,labels[p.state]));if(stale(p,now))box.append(c("span","stale","Stale snapshot"));return box;}
function field(label:string,value:string){const d=c("div","field");d.append(c("small","label",label),c("span","field-value",value));return d;}
function order(p:Project):number{return p.state==="needs-owner"?0:p.state==="blocked"||p.state==="stop-requested"?1:p.state==="in-progress"?2:p.state==="planned"?3:4;}
function availableStore(ctx:GlassContext){let s=sessions.get(ctx.client);if(!s){s=start();sessions.set(ctx.client,s);}return s;}
export function createProjectDesk(ctx:GlassContext,opts:{local?:boolean;now?:()=>number}={}) {
 const state=availableStore(ctx), wrapper=c("section","desk");wrapper.setAttribute("aria-label","Project desk");
 const local=opts.local??localGlass(globalThis.location),today=()=>state.sample?DEMO_AS_OF:(opts.now?.()??Date.now());
 const header=c("div","head"),brand=c("div","brand");const glyph=c("span","brand-icon");glyph.append(icon("layers"));
 const copy=c("div","headline");copy.append(c("p","eyebrow","WORKSPACE  /  PROJECTS"),c("h2","title","Project desk"));brand.append(glyph,copy);
 const actions=c("div","head-actions"),file=el("input");file.type="file";file.accept=".json,application/json";file.hidden=true;file.setAttribute("aria-label","Choose local project snapshot");
 const importing=act("Import snapshot",()=>file.click(),"secondary","download");
 if(!local){importing.disabled=true;importing.title="Requires your owner's local Glass session.";}
 const example=act("View example",()=>{state.sample=!state.sample;state.selected=null;state.offset=0;state.query="";state.filter="all";state.tab="Focus";pending=null;notice="";render();},"quiet");
 actions.append(example,importing,file);header.append(brand,actions);
 const source=c("p","source");const toolbar=c("div","toolbar"),nav=el("nav","pd-nav");nav.setAttribute("aria-label","Project views");
 const tabs=new Map<Tab,HTMLButtonElement>();for(const t of ["Focus","Week","Projects"] as Tab[]){const b=act(t,()=>{state.tab=t;render();},"tab");nav.append(b);tabs.set(t,b);}
 const search=el("input","pd-search");search.type="search";search.placeholder="Find a project or worker";search.setAttribute("aria-label","Find a project or worker");search.value=state.query;
 search.addEventListener("input",()=>{state.query=search.value.slice(0,100);paint();});
 const filter=el("select","pd-filter");filter.setAttribute("aria-label","Project status filter");
 for(const [v,n] of [["all","All states"],["needs","Needs attention"],["stale","Stale snapshots"],["planned","Planned"],["complete","Complete"]]){
 const o=el("option",undefined,n);o.value=v;filter.append(o);}filter.value=state.filter;
 filter.addEventListener("change",()=>{state.filter=filter.value;paint();});const tools=c("div","tools");tools.append(search,filter);toolbar.append(nav,tools);
 const callout=c("div","notice");callout.setAttribute("role","status");const layout=c("div","layout"),main=c("div","main"),side=c("aside","detail");side.setAttribute("aria-label","Project details");const foot=c("p","foot","Plans are not dispatches. Commands and approvals stay in your personal Dot.");
 layout.append(main,side);wrapper.append(header,source,toolbar,callout,layout,foot);
 let pending:Project[]|null=null,notice="",dead=false,checkSeq=0,detailId:string|null=null,detailAction:HTMLElement|null=null;
 const rows=()=>state.sample?EXAMPLES:state.rows;
 function paintNotice(){callout.replaceChildren();if(pending){callout.append(c("span","notice-copy",pending.length+" project(s) prepared for this owner’s local Glass. Only redacted summaries are shown in this tab; nothing is sent, scheduled or saved in browser storage."),
 act("Use in this tab",()=>{try{state.rows=mergeProjection(state.rows,pending!);state.sample=false;state.selected=null;state.offset=0;state.query="";state.filter="all";notice="Snapshot loaded in this tab. The file stays on your PC.";}catch(err){notice=(err as Error).message;}pending=null;render();},"primary"),act("Cancel import",()=>{pending=null;notice="Import canceled.";render();},"quiet"));}
 else if(notice)callout.append(c("span","notice-copy",notice));callout.hidden=!pending&&!notice;}
 file.addEventListener("change",async()=>{const f=file.files?.[0];file.value="";if(!f||!local||dead)return;
 try{if(f.size>65536)throw Error("Snapshot exceeds 64 KiB.");const raw=await f.text();if(dead)return;pending=readProjection(raw,opts.now?.()??Date.now());notice="";}catch(e){pending=null;notice="Could not import: "+(e as Error).message;}paintNotice();});
 function render(){if(dead)return;const now=today();source.textContent=state.sample?"Example data  ·  Snapshot: 10 Dec 2026, 18:00 UTC  ·  Not connected to Dot":
 "Owner’s local Glass  ·  "+(state.rows.length?state.rows.length+" imported projects  ·  Manual snapshots, not a live feed":"No project snapshot loaded")+"  ·  UTC";
 example.textContent=state.sample?"Exit example":"View example";example.setAttribute("aria-pressed",String(state.sample));search.value=state.query;filter.value=state.filter;
 for(const [k,b] of tabs)b.setAttribute("aria-pressed",String(k===state.tab));toolbar.hidden=!rows().length;paintNotice();paint(now);}
 function open(p:Project,trigger?:HTMLElement){state.selected=p.id;detailAction=trigger??null;drawDetail(p);side.querySelector<HTMLElement>(".pd-detail-title")?.focus({preventScroll:true});}
 function close(){state.selected=null;detailId=null;++checkSeq;side.replaceChildren();side.hidden=true;layout.classList.remove("pd-with-detail");detailAction?.focus?.({preventScroll:true});}
 function card(p:Project,now:number){const article=el("article","pd-card");article.dataset.project=p.id;
 const top=c("div","card-head"),type=c("span","project-scope",p.workspace+"  /  "+p.phase);top.append(type,kindTag(p,now));
 const title=c("h3","card-title",p.title),checkpoint=c("p","checkpoint",p.checkpoint);
 const meta=c("p","meta",p.worker+"  ·  "+sourceLabel(p)+"  ·  "+dateLabel(p.observedAt,true)+" UTC"+(state.sample?"  ·  Example":""));
 const result=c("div","result-chips");for(const a of p.outcomes.slice(0,2)){const o=c("span","result-mini");o.append(icon(resultGlyph(a.kind)),el("span",undefined,a.title));result.append(o);}
 if(!p.outcomes.length)result.append(c("span","muted","No result shared"));
 const last=c("div","card-bottom"),next=c("div","next");if(p.need)next.append(c("p","need",p.need));if(p.nextAt)next.append(c("small","schedule","Planned: "+dateLabel(p.nextAt,true)+" UTC"));
 const b=act(p.state==="needs-owner"?"Review decision":"View project",()=>open(p,b),"card-action");b.dataset.open=p.id;b.append(icon("chevron"));last.append(next,b);
 article.append(top,title,checkpoint,meta,result,last);return article;}
 function drawDetail(p:Project){detailId=p.id;const seq=++checkSeq;side.replaceChildren();side.hidden=false;layout.classList.add("pd-with-detail");
 const top=c("div","detail-top");top.append(c("span","eyebrow","PROJECT FILE"),act("Close",close,"quiet","close"));const name=c("h3","detail-title",p.title);name.tabIndex=-1;
 const info=c("div","detail-fields");info.append(field("Phase",p.phase),field("Worker",p.worker),field("Workspace",p.workspace),field("Observed",dateLabel(p.observedAt,true)+" UTC"));
 side.append(top,name,kindTag(p,today()),info,c("h4","section-label","Latest checkpoint"),c("p","detail-copy",p.checkpoint),c("small","source-line",(state.sample?"Example · ":"")+sourceLabel(p)+" · revision "+p.revision));
 if(p.need)side.append(c("h4","section-label","Needs attention"),c("p","detail-copy",p.need));
 side.append(c("h4","section-label","Results & evidence"));if(!p.outcomes.length)side.append(c("p","muted","No results were shared."));
 for(const a of p.outcomes){const d=el("details","pd-outcome"),s=el("summary");s.append(icon(resultGlyph(a.kind)),c("span","e-title",a.title),c("small","e-type",a.kind));d.append(s,c("p","e-note",a.note),c("small","source-line",dateLabel(a.at,true)+" UTC · "+sourceLabel(p)));side.append(d);}
 const pageWrap=c("div","page-link");side.append(pageWrap);
 if(p.pageId&&!state.sample){
 const id=p.pageId;const valid=()=>!dead&&seq===checkSeq&&detailId===p.id;
 const failed=(status:PageCheck)=>{pageWrap.replaceChildren(c("p","page-error",status==="missing"?"Notebook page missing or archived. The project record is still here.":"Notebook unavailable or access not confirmed. No new permission was requested."),act("Check again",()=>{if(valid())drawDetail(p);},"quiet"));};
 pageWrap.append(c("span","muted","Checking Notebook availability…"));
 void inspectPage(ctx,id).then(status=>{if(!valid())return;if(status!=="available")return failed(status);
 const go=act("Open Field Notebook",async()=>{go.disabled=true;const next=await inspectPage(ctx,id);if(!valid())return;if(next!=="available")return failed(next);ctx.navigate({name:"command",tab:"page",pageId:id});},"secondary","book");
 go.dataset.pageRoute=routeHref({name:"command",tab:"page",pageId:id});pageWrap.replaceChildren(go);});
 }else pageWrap.append(c("small","source-line",state.sample?"Example only · no private Notebook page connected.":"No Notebook page linked."));
 const cmd=el("details","pd-command"),s=el("summary",undefined,p.route==="resume"?"Resume an exact worker":p.route==="start"?"Draft a new start":"Check status in Dot");cmd.append(s,c("p","e-note",commandDraft(p)),c("small","source-line","Copy manually into your existing private Dot. This board cannot send or confirm execution."));side.append(cmd);}
 function paint(now=today()){if(dead)return;main.replaceChildren();const all=rows();const q=state.query.trim().toLowerCase();
 const found=all.filter(p=>(!q||[p.title,p.workspace,p.worker,p.phase].some(x=>x.toLowerCase().includes(q)))&&(state.filter==="all"||state.filter==="needs"&&order(p)<=1||state.filter==="stale"&&stale(p,now)||state.filter===p.state)).sort((a,b)=>order(a)-order(b)||b.observedAt.localeCompare(a.observedAt)||a.title.localeCompare(b.title));
 if(!all.length){const empty=c("div","empty");const mark=c("span","empty-icon");mark.append(icon("book"));empty.append(mark,c("h3","card-title","Bring one project into view"),c("p","checkpoint","Import a redacted local snapshot to see the last checkpoint, results and planned work. Your conversations stay in Dot."),act("Explore the example",()=>example.click(),"primary"));main.append(empty);}
 else if(state.tab==="Week"){const begin=weekStart(now)+state.offset*7*DAY;const h=c("div","section-head");h.append(c("h3","section-heading","Week of "+dateLabel(new Date(begin).toISOString())),c("span","muted","UTC"),act("Previous week",()=>{state.offset=Math.max(-260,state.offset-1);paint();},"quiet"),act("Next week",()=>{state.offset=Math.min(260,state.offset+1);paint();},"quiet"));main.append(h);
 const days=c("div","days");for(let i=0;i<7;i++){const start=begin+i*DAY,t=new Date(start);const day=c("section","day");const date=c("div","day-num");date.append(c("small","day-name",t.toLocaleString("en-GB",{weekday:"short",timeZone:"UTC"})),c("span","day-date",String(t.getUTCDate())));const x=c("div","appointments");const matches=found.filter(p=>p.nextAt&&Date.parse(p.nextAt)>=start&&Date.parse(p.nextAt)<start+DAY).sort((a,b)=>a.nextAt!.localeCompare(b.nextAt!));
 for(const p of matches){const bt=act(p.title,()=>open(p,bt),"appt");bt.append(c("span","appt-time",p.nextAt!.slice(11,16)));bt.append(c("small","appt-label","Planned · "+p.worker));x.append(bt);}if(!matches.length)x.append(c("small","unplanned","No block"));day.append(date,x);days.append(day);}main.append(days,c("p","foot","Only dated plans appear here. Unscheduled work remains in Projects."));}
 else{const heads=state.tab==="Projects"?[["All projects",found] as const]:[["Needs your attention",found.filter(p=>order(p)<=1)] as const,["Other projects",found.filter(p=>order(p)>1)] as const];
 for(const [label,items] of heads){if(!items.length)continue;const section=c("section","group"),h=c("div","section-head");h.append(c("h3","section-heading",label),c("small","count",String(items.length)));section.append(h);const grid=c("div",state.tab==="Projects"?"grid":"cards");for(const p of items)grid.append(card(p,now));section.append(grid);main.append(section);}
 if(!found.length)main.append(c("p","empty","No projects match. Change the search or status filter."));}
 const selected=found.find(p=>p.id===state.selected);if(selected)drawDetail(selected);else{side.hidden=true;side.replaceChildren();layout.classList.remove("pd-with-detail");detailId=null;++checkSeq;}}
 wrapper.addEventListener("keydown",ev=>{if((ev as KeyboardEvent).key==="Escape"&&state.selected){ev.preventDefault();close();}});render();
 return {element:wrapper,destroy(){dead=true;pending=null;++checkSeq;}};
}
