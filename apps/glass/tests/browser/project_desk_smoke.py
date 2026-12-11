"""Runs-to-native-Notebook browser contract. Disposable DB, loopback only; not a live gateway or Dot.
Run after npm ci && npm run build in apps/glass. Requires Python deps from the gateway + playwright + uvicorn.
Set GLASS_TEST_CHROMIUM to a known Chromium binary (or install Playwright's browser), GLASS_QA_DIR optionally.
"""
from datetime import datetime, timezone
from pathlib import Path
import json, os, socket, sys, tempfile, threading, time
from types import SimpleNamespace
from urllib.parse import urlparse
import uvicorn
from fastapi import FastAPI
from playwright.sync_api import sync_playwright
ROOT=Path(__file__).resolve().parents[4]
sys.path.insert(0,str(ROOT/"apps/device-gateway"))
from cyclone_device_gateway.command.api import create_command_router
from cyclone_device_gateway.command.center import CommandCenter
from cyclone_device_gateway.glass import LaunchCodes, create_glass_router
ZONE="UTC"
def main():
 with tempfile.TemporaryDirectory() as td:
  dirname=Path(td); out=Path(os.environ.get("GLASS_QA_DIR",td));out.mkdir(parents=True,exist_ok=True)
  c=CommandCenter(dirname/"fixture.db",object(),lambda:[]);codes=LaunchCodes()
  doc=c.pages.create({"title":"Synthetic project field notes"}); key=doc["id"]
  c.pages.update(key,{"version":doc["version"],"blocks":[{"type":"p","text":[{"t":"Private fixture sentinel: only visible after the Notebook route is opened."}]}]})
  assert hasattr(c,"notebook"), "Combined acceptance requires Field Notebook."
  c.notebook.enable(key,{})  # Disposable fixture only, not a Glass action or permission.
  test_token="disposable-synthetic-glass-qa-token";app=FastAPI()
  @app.get("/v1/fleet")
  def fleet(): return {"devices":[]}
  app.include_router(create_command_router(SimpleNamespace(command=c),test_token))
  app.include_router(create_glass_router(test_token,codes,Path(os.environ.get("GLASS_DIST",ROOT/"apps/glass/dist"))))
  sock=socket.socket();sock.bind(("127.0.0.1",0));port=sock.getsockname()[1];origin="http://127.0.0.1:"+str(port);srv=uvicorn.Server(uvicorn.Config(app,log_level="critical",access_log=False));thread=threading.Thread(target=lambda:srv.run(sockets=[sock]),daemon=True);thread.start()
  try:
   for _ in range(250):
    if srv.started:break
    time.sleep(.025)
   assert srv.started
   initial={"id":"project-proof","revision":4,"title":"Native project proof","workspace":"Synthetic local PC","phase":"Pilot review","worker":"Design reviewer","workerRef":"visual-test-03","route":"resume","state":"needs-owner","source":"owner-note","observedAt":"2026-12-10T16:20:00Z","checkpoint":"Narrow and wide views preserve the retry.","need":"Choose the approved slice.","nextAt":"2026-12-11T09:30:00Z","pageId":key,"outcomes":[{"title":"Responsive render","kind":"render","at":"2026-12-10T14:00:00Z","note":"390 and 1280 fixture views."},{"title":"Focus repair patch","kind":"patch","at":"2026-12-09T15:00:00Z","note":"The invalid input kept focus."}]}
   # These documented sample dates belong to one test clock, not the hosted runner's wall clock.
   fixture_now=datetime(2026,12,10,18,0,tzinfo=timezone.utc)
   def filedata(rows):return {"name":"synthetic-approved-snapshot.json","mimeType":"application/json","buffer":json.dumps({"schema":"cyclone-projects/1","audience":"this-owners-local-glass","projects":rows}).encode()}
   checks=[]
   def ck(what,ok):assert ok,what;checks.append(what)
   with sync_playwright() as pw:
    args={"headless":True,"args":["--no-sandbox","--disable-dev-shm-usage"]};chrome=os.environ.get("GLASS_TEST_CHROMIUM")
    if chrome:args["executable_path"]=chrome
    b=pw.chromium.launch(**args)
    for width,height,keyname in [(1440,1000,"desktop"),(390,844,"phone")]:
     ctx=b.new_context(viewport={"width":width,"height":height},timezone_id=ZONE,color_scheme="light",reduced_motion="reduce");p=ctx.new_page();p.set_default_timeout(12000);errors=[];p.on("pageerror",lambda e: errors.append(str(e)));req=[]
     p.clock.set_fixed_time(fixture_now)  # Date only: timers, fetches and real DOM updates still run.
     p.on("request",lambda r:req.append((r.method,urlparse(r.url).path)))
     p.goto(origin+"/glass/#code="+codes.issue());p.wait_for_url("**/#/devices",timeout=20000);nav=p.locator('a[href="#/runs"]').first
     if not nav.is_visible():p.locator('button[aria-controls="cyclone-navigation"]').first.click()
     nav.click();p.get_by_role("heading",name="Project desk").wait_for()
     desk=p.get_by_role("region",name="Project desk")
     ck(keyname+" starts empty; phone not required",desk.get_by_text("Bring one project into view").is_visible());desk.get_by_role("button",name="View example",exact=True).click()
     ck(keyname+" explicit sample source and UTC",desk.locator(".pd-source").inner_text().startswith("Example data") and "UTC" in desk.locator(".pd-source").inner_text())
     ck(keyname+" stale and two outcomes visible",desk.get_by_text("Stale snapshot",exact=True).count()>0 and desk.locator("[data-project='novra-visual'] .pd-result-mini").count()==2)
     p.screenshot(path=str(out/(keyname+"-focus.png")));desk.locator("[data-open='novra-visual']").click();detail=desk.get_by_role("complementary",name="Project details")
     ck(keyname+" exact project and evidence",detail.get_by_text("Latest checkpoint",exact=True).is_visible() and detail.locator(".pd-outcome").count()==2);detail.get_by_text("Adverse-state repair",exact=True).click()
     ck(keyname+" artifact opens",detail.get_by_text("Kept the typed value",exact=False).is_visible());desk.get_by_role("button",name="Week",exact=True).click()
     ck(keyname+" week chronology and selection survive",desk.get_by_text("Week of 7 Dec").is_visible() and detail.get_by_role("heading",name="Novra visual study").is_visible());desk.get_by_role("button",name="Focus",exact=True).click()
     ck(keyname+" back to original selection",detail.get_by_role("heading",name="Novra visual study").is_visible());p.screenshot(path=str(out/(keyname+"-detail.png")))
     detail.get_by_role("button",name="Close",exact=True).click();desk.get_by_role("button",name="Week",exact=True).click();p.screenshot(path=str(out/(keyname+"-week.png")));desk.get_by_role("button",name="Projects",exact=True).click()
     desk.get_by_label("Find a project or worker").fill("Notebook");ck(keyname+" project search filters",desk.locator(".pd-card").count()==1);desk.get_by_label("Find a project or worker").fill("")
     ck(keyname+" responsive width",p.evaluate("document.documentElement.scrollWidth <= innerWidth+1"))
     desk.get_by_role("button",name="Exit example",exact=True).click();ck(keyname+" sample never queried a Notebook",not any("/pages/" in v for _,v in req))
     if keyname=="desktop":
      stale={**initial,"id":"older-project","title":"Stale missing project","revision":1,"observedAt":"2026-12-06T16:20:00Z","pageId":"pg_missing001","outcomes":[],"state":"blocked"}
      upload=desk.locator('input[type="file"]');confirm=desk.get_by_role("button",name="Use in this tab",exact=True)
      current=desk.locator("[data-open='project-proof']");older=desk.locator("[data-open='older-project']")
      # File.text() and validation are asynchronous. Wait for the real user-visible outcome, not a sleep.
      upload.set_input_files(filedata([{**initial,"observedAt":"2026-12-10T18:05:00Z"}]))
      desk.get_by_text("Could not import: The observation is in the future.",exact=True).wait_for()
      ck("future import is refused without authority",not confirm.count() and not current.count())
      upload.set_input_files(filedata([initial,stale]));confirm.wait_for(state="visible")
      ck("import requires explicit local confirmation",not current.count() and not older.count())
      desk.get_by_role("button",name="Cancel import",exact=True).click()
      desk.get_by_text("Import canceled.",exact=True).wait_for()
      ck("cancel leaves both records absent",not confirm.count() and not current.count() and not older.count())
      upload.set_input_files(filedata([initial,stale]));confirm.wait_for(state="visible");confirm.click()
      current.wait_for(state="visible");older.wait_for(state="visible")
      ck("confirmation imports exactly the two approved projects",not confirm.count() and desk.locator(".pd-card").count()==2)
      desk.locator("[data-open='older-project']").click();ck("true missing PageStore ID yields named fallback",desk.get_by_text("Notebook page missing or archived.",exact=False).wait_for() is None);ck("missing never silently creates or links",not desk.get_by_role("button",name="Open Field Notebook").count())
      desk.locator("[data-open='project-proof']").click();link=desk.get_by_role("button",name="Open Field Notebook");link.wait_for()
      ck("Runs reads no Notebook state, actors or grants",not any("/notebooks/" in v for _,v in req))
      ck("page body not fetched during project lookup",not any(v=="/v1/cc/pages/"+key for _,v in req) and not p.get_by_text("Private fixture sentinel:",exact=False).count())
      ck("exact canonical route",link.get_attribute("data-page-route")=="#/command/page/"+key);link.click();p.wait_for_url("**/#/command/page/"+key);p.locator(".ws-title").wait_for()
      ck("real native editor opens persistent page",p.locator(".ws-title").input_value()=="Synthetic project field notes" and p.get_by_text("Private fixture sentinel:",exact=False).count()>0);pane=p.get_by_role("region",name="Page agents");pane.wait_for();pane.get_by_role("button",name="Attach first agent").wait_for();ck("enabled persistent Field Notebook is present; no agent visit created",pane.get_by_text("Page agents",exact=True).is_visible());p.screenshot(path=str(out/"notebook-route.png"))
      p.go_back();p.wait_for_url("**/#/runs");link=p.get_by_role("button",name="Open Field Notebook");link.wait_for();ck("return preserves selected project and two prior outcomes",p.locator(".pd-detail-title").inner_text()=="Native project proof" and p.locator(".pd-detail .pd-outcome").count()==2)
      c.pages.archive(key);link.click();p.get_by_text("Notebook page missing or archived.",exact=False).wait_for();ck("archived between check and open remains on Runs",p.url.endswith("/#/runs") and not link.count())
      ck("no unauthorized run or send requests",not any(m in ("POST","PUT","PATCH","DELETE") and v!="/v1/glass/session" for m,v in req))
      p.reload();p.get_by_role("heading",name="Bring one project into view").wait_for();ck("hard reload clears tab-held summaries",not p.get_by_text("Native project proof").count())
     ck(keyname+" no script errors",not errors);ctx.close()
    b.close()
   (out/"browser-checks.json").write_text(json.dumps(checks,indent=2));print(f"{len(checks)} real-browser assertions passed; available, missing and post-check archive covered.")
  finally:srv.should_exit=True;thread.join(6);sock.close();c.stop()
if __name__=="__main__":main()
