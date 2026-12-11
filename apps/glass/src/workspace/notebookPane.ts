import type { GlassContext } from "../app.js";
import { el, setChildren } from "../ui/dom.js";
import { iconSlot } from "../ui/icons.js";
import { parseConversation } from "../services/ai.js";
import { avatarUri, localPageLink } from "./notebookIdentity.js";

interface Actor { id: string; name: string }
interface Visit { id: string; conversationId: string; actorId: string; state: string; expiresAt: number; started: number }
interface Change { seq: number; actorId: string; nameAtWrite: string; verb: string; target: string; at: number }
interface State { enabled: boolean; actors?: Actor[]; visits?: Visit[]; changes?: Change[]; tableId?: string }
const label = (n: string) => n === "notebook_checkpoint" ? "Added a checkpoint" : "Added an evidence row";
function button(text: string, handler: () => void, style = "") {
  const b = el("button", "fn-btn " + style, text); b.type = "button"; b.addEventListener("click", handler); return b;
}
function face(actorId: string, small = false) {
  const i = el("img", small ? "fn-face fn-face-mini" : "fn-face"); i.alt = ""; i.width = small ? 24 : 44; i.height = i.width;
  i.src = avatarUri(actorId); return i;
}

export function createNotebookPane(ctx: GlassContext, pid: string, changed: () => void) {
  const element = el("section", "fn-pane"); element.setAttribute("aria-label", "Page agents");
  const head = el("div", "fn-head"), body = el("div", "fn-body");
  const marker = el("span", "fn-mark"); marker.append(iconSlot("span", "", "book"));
  const headCopy = el("div", "fn-head-copy"); headCopy.append(el("small", "fn-eyebrow", "FIELD NOTEBOOK"), el("h2", "", "Page agents"));
  const notice = el("p", "fn-notice"); notice.setAttribute("role", "status");
  const copy = button("Copy private link", () => void copyLink(), "fn-link"); copy.title = "Local page address only. Grants no permissions.";
  let selection = "", disposed = false, activeRequest = 0, busy = false, timer: ReturnType<typeof setTimeout> | null = null;
  let state: State = { enabled: false }, threadSeq = 0, openHistory = false;
  const drafts = new Map<string,string>();
  head.append(marker, headCopy, copy); element.append(head,body,notice);
  const base = "/v1/cc/notebooks/" + encodeURIComponent(pid);
  const show = (s: string) => { if (!disposed) notice.textContent = s; };
  function localDate(t:number) { return new Date(t).toLocaleString(undefined, {month:"short",day:"numeric",hour:"2-digit",minute:"2-digit"}); }
  async function copyLink() {
    try {
      const url = localPageLink(location.origin,pid);
      try { await navigator.clipboard.writeText(url); show("Copied. Open in a signed-in Glass tab on this PC. No access is granted."); }
      catch { const i = el("input","fn-manual"); i.readOnly = true; i.value = url; i.setAttribute("aria-label","Private page address");
        notice.textContent = "Copy this address. It only works in authenticated local Glass. "; notice.append(i); i.focus(); i.select(); }
    } catch (e) { show((e as Error).message); }
  }
  async function run<T>(act:()=>Promise<T>, done?:(r:T)=>void) {
    if (busy) return; busy = true;
    try {const out = await act(); if (disposed) return; done?.(out); await refresh();}
    catch(e){show((e as Error).message || "Not saved. Your text is still here.");}
    finally {busy=false;}
  }
  async function refresh() {
    const order=++activeRequest;
    try {const next=await ctx.client.get<State>(base);if(disposed || order!==activeRequest) return;state=next;render();}
    catch(e) {if(!disposed && order===activeRequest){setChildren(body,el("p","fn-muted","This gateway cannot open page agents."));show((e as Error).message);}}
  }
  function newVisit(aid?:string) {void run(()=>ctx.client.post<{visitId:string}>(base+"/visits",aid?{actorId:aid}:{}),out=>{
    selection=out.visitId; show("A fresh page conversation is ready. This visit starts read only.");
  });}
  function render() {
    if (timer) {clearTimeout(timer);timer=null;}
    setChildren(body);
    if (!state.enabled) {
      body.append(el("p","fn-muted","Give a local Cyclone agent a home on this page. Its evidence table, checkpoints and change history stay here."),
        button("Enable field notebook",()=>void run(()=>ctx.client.post(base+"/enable",{}),()=>{changed();show("Added this page’s evidence table and calendar view.");}),"fn-primary"),
        el("small","fn-hint","Adds a native evidence table. No model is called."));
      return;
    }
    const actors=state.actors??[], visits=state.visits??[];
    const chosen=visits.find(v=>v.id===selection)??visits[0];selection=chosen?.id??"";
    const actor=actors.find(a=>a.id===chosen?.actorId);
    const top=el("div","fn-band"), identity=el("div","fn-id");
    if (actor) identity.append(face(actor.id));
    const who=el("div","fn-who");
    who.append(el("strong","",actor?.name??"No agent attached"),el("small","fn-muted",chosen?"Cyclone native · Page-owned conversation":"Attach an agent to start a local, page-owned conversation."));
    identity.append(who);top.append(identity);
    const more=el("details","fn-admin"), summary=el("summary","fn-btn","Manage agents");more.append(summary);
    const menu=el("div","fn-agentmenu");
    if(actors.length){const pick=el("select","fn-select");pick.setAttribute("aria-label","Returning agent");
      for(const a of actors){const o=el("option","",a.name);o.value=a.id;pick.append(o);}
      menu.append(pick,button("Start fresh visit",()=>newVisit(pick.value)));}
    menu.append(button("Attach new agent",()=>newVisit()));more.append(menu);top.append(more);body.append(top);
    if(!chosen){body.append(button("Attach first agent",()=>newVisit(),"fn-primary"));return;}
    if(visits.length>1){const group=el("label","fn-picker","Page visits ");const sel=el("select","fn-select");sel.setAttribute("aria-label","Page visits");
      for(const v of visits){const a=actors.find(x=>x.id===v.actorId);const o=el("option","",(a?.name??"Agent")+" · "+localDate(v.started));o.value=v.id;sel.append(o);}
      sel.value=chosen.id;sel.addEventListener("change",()=>{selection=sel.value;render();});group.append(sel);body.append(group);}
    const canWrite=chosen.expiresAt>Date.now(), policy=el("div","fn-policy");
    policy.append(el("span","fn-mode",canWrite?"Can append to this page":"Read only"),el("small","fn-muted",canWrite?"Until "+localDate(chosen.expiresAt):"Cannot change evidence or checkpoints."),
      button(canWrite?"Revoke edits":"Allow edits for 20 min",()=>void run(()=>ctx.client.post(base+"/visits/"+chosen.id+"/grant",{mode:canWrite?"read":"write20"}),()=>show(canWrite?"Edits revoked.":"Only this visit may append evidence or checkpoints."))));
    body.append(policy);
    const dialogue=el("div","fn-dialogue");dialogue.setAttribute("aria-label","Page conversation");
    const messages=el("div","fn-messages");dialogue.append(messages); const own=++threadSeq;
    void ctx.client.get("/v1/cc/ai/conversations/"+encodeURIComponent(chosen.conversationId)).then(raw=>{
      if(disposed||own!==threadSeq)return;
      const cv=parseConversation(raw);
      if(cv.pageId!==pid){show("This conversation is not attached to this page.");return;}
      const items=cv.messages.filter(m=>m.text).slice(-5);
      if (!items.length) messages.append(el("p","fn-muted","Nothing has been sent. A new message uses the model configured in Cyclone."));
      for(const m of items){const line=el("div","fn-line");line.append(el("strong","",m.role==="user"?"You":m.role==="assistant"?actor?.name??"Agent":"Cyclone"),el("span","",m.text));messages.append(line);}
      if(cv.state==="working"){messages.append(el("small","fn-mode","Working on this page"));timer=setTimeout(()=>void refresh(),1700);}
    }).catch((e:Error)=>{if(!disposed&&own===threadSeq)show(e.message);});
    const form=el("form","fn-compose"), input=el("textarea","fn-input");input.setAttribute("aria-label","Message this page agent"); input.placeholder="Ask about this page…";input.rows=2;
    input.value=drafts.get(chosen.id)??"";input.addEventListener("input",()=>drafts.set(chosen.id,input.value));
    const send=el("button","fn-btn fn-primary","Send");send.type="submit";form.append(input,send);
    form.addEventListener("submit",e=>{e.preventDefault();const submitted=input.value,text=submitted.trim();if(!text)return;
      void run(()=>ctx.client.post(base+"/visits/"+chosen.id+"/message",{text}),()=>{if(drafts.get(chosen.id)===submitted)drafts.delete(chosen.id);show("Sent to this page’s native agent.");changed();});});
    dialogue.append(form);body.append(dialogue);
    const history=el("details","fn-history"); history.open=openHistory; history.addEventListener("toggle",()=>{openHistory=history.open;});
    history.append(el("summary","","Recorded agent changes · "+(state.changes?.length??0)));
    if (!state.changes?.length) history.append(el("p","fn-muted","No agent writes yet. Messages are not proof of changes."));
    for(const c of state.changes??[]){const item=el("div","fn-change");item.append(face(c.actorId,true),el("strong","",c.nameAtWrite),el("span","",label(c.verb)),el("time","",localDate(c.at)));history.append(item);}
    body.append(history,el("small","fn-hint","This page is local. Personal Dot, Codex and Claude chats are not connected or mirrored."));
  }
  return {element, refresh, focus(){element.scrollIntoView?.({block:"start"});(element.querySelector<HTMLTextAreaElement>("textarea") ?? element.querySelector<HTMLElement>(".fn-body button") ?? copy).focus();},
    destroy(){disposed=true;threadSeq++;if(timer)clearTimeout(timer);drafts.clear();}};
}
