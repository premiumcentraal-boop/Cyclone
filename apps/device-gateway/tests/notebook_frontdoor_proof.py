"""Private rehearsal. A real Windows browser, real Glass launcher/session, native AI loop and DB.
Uses only a throwaway directory, two synthetic turns, and a scripted provider (never calls OpenRouter).
Run with env PYTHONPATH=apps/device-gateway and --chrome /path/to/your/existing/chrome --out /new/empty/dir.
"""
import argparse, asyncio, base64, json, os, secrets, socket, subprocess, sys, tempfile, time
from pathlib import Path
from types import SimpleNamespace
from urllib.request import urlopen
import uvicorn
from fastapi import FastAPI
from websockets.asyncio.client import connect
from cyclone_device_gateway.command.api import create_command_router
from cyclone_device_gateway.command.center import CommandCenter
from cyclone_device_gateway.glass.api import LaunchCodes, create_glass_router
from test_command_ai import Contract, FakeRouter, ready, answer, call

def serve(path,port,channel):
    root=Path(__file__).resolve().parents[2]  # apps/ houses both device-gateway and glass
    stage=Path(path);router=FakeRouter();c=CommandCenter(stage/"command.db",Contract(),lambda:[],ai={"send":router,"spawn":lambda f:f()})
    ready(c);pidfile=stage/"fixture-page.txt"
    if not pidfile.exists():
        p=c.pages.create({"title":"Archive field notes","blocks":[{"id":"bintro01","type":"p","text":[{"t":"Private acceptance fixture. Compare two local catalog observations before the next checkpoint."}]}]})
        pidfile.write_text(p["id"])
    pid=pidfile.read_text()
    def response(payload):
        tools={x["function"]["name"] for x in payload["tools"]};assert tools=={"notebook_read","notebook_add_evidence","notebook_checkpoint"}
        role=payload["messages"][-1]["role"];find="Copper label confirmed" if channel==1 else "Binding matches index"
        if role=="user":return answer(calls=[call("notebook_read",{})],cost=0)
        data=json.loads(payload["messages"][-1]["content"])
        if "rows" in data:
            if channel==2:assert any(r["finding"]=="Copper label confirmed" for r in data["rows"])
            return answer(calls=[call("notebook_add_evidence",{"requestKey":"browser-run-"+str(channel),"version":data["version"],
                    "finding":find,"source":"Fictional local catalog "+str(channel),"day":"2026-12-11"})],cost=0)
        return answer("Saved: "+find+"." if data.get("saved") else "No change: "+data.get("error","unknown"),cost=0)
    router.script=[response]*8
    codes=LaunchCodes();token=secrets.token_urlsafe(34);app=FastAPI()
    app.include_router(create_command_router(SimpleNamespace(command=c),token))
    app.include_router(create_glass_router(token,codes,(root/"glass"/"dist").resolve()))
    # Anonymous pipe emits ephemeral *fixture-only* bootstrap for the parent, never persisted or printed by parent.
    print(json.dumps({"page":pid,"code":codes.issue()}),flush=True)
    uvicorn.run(app,host="127.0.0.1",port=port,log_level="critical",access_log=False)

def free():
    with socket.socket() as s:s.bind(("127.0.0.1",0));return s.getsockname()[1]
def hide():return getattr(subprocess,"CREATE_NO_WINDOW",0)
def stop(p):
    if p and p.poll() is None:p.terminate();p.wait(timeout=10)
async def trial(chrome,out):
    out=Path(out).resolve()
    if out.exists() and any(out.iterdir()):raise RuntimeError("Proof destination must be empty")
    out.mkdir(parents=True,exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="cyclone-fn-proof-") as tmp:
        tmp=Path(tmp);port=free();debug=free();origin="http://127.0.0.1:"+str(port);proc=None;br=None;ws=None;receipt=[]
        async def open_gateway(channel):
            nonlocal proc
            proc=subprocess.Popen([sys.executable,"-B",__file__,"--fixture",str(tmp),"--port",str(port),"--round",str(channel)],
                stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,text=True,creationflags=hide())
            boot=json.loads(proc.stdout.readline()); proc.stdout.close()
            for _ in range(120):
                try:
                    with urlopen(origin+"/glass/",timeout=1) as g:
                        if g.status==200:break
                except OSError:await asyncio.sleep(.1)
            else:raise RuntimeError("Fixture gateway not responding")
            return boot
        try:
            a=await open_gateway(1)
            br=subprocess.Popen([str(chrome),"--headless","--disable-gpu","--disable-extensions","--disable-background-networking",
            "--no-first-run","--disable-component-update","--remote-debugging-address=127.0.0.1","--remote-debugging-port="+str(debug),
            "--user-data-dir="+str(tmp/"browser"),"about:blank"],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,creationflags=hide())
            for _ in range(120):
                try:
                    with urlopen("http://127.0.0.1:"+str(debug)+"/json/list",timeout=1) as t:target=json.load(t)[0]["webSocketDebuggerUrl"]
                    break
                except (OSError,IndexError,KeyError):await asyncio.sleep(.12)
            else:raise RuntimeError("Clean browser did not open")
            ws=await connect(target,max_size=16_000_000);num=0
            async def cdp(method,**params):
                nonlocal num
                num+=1;this=num;await ws.send(json.dumps({"id":this,"method":method,"params":params}))
                while True:
                    m=json.loads(await ws.recv())
                    if m.get("id")==this:
                        if "error" in m:raise RuntimeError(method+": "+str(m["error"]))
                        return m["result"]
            async def js(s):
                x=await cdp("Runtime.evaluate",expression=s,awaitPromise=True,returnByValue=True)
                if "exceptionDetails" in x:raise RuntimeError("Browser action did not resolve: "+x["exceptionDetails"]["text"])
                return x["result"].get("value")
            async def wait(s):
                for _ in range(90):
                    try:
                        if await js(s):return
                    except RuntimeError:pass
                    await asyncio.sleep(.12)
                info=await js("({route:location.hash.startsWith('#/command')?location.hash:'other', visible:(document.querySelector('.fn-pane')?.innerText??document.body.innerText).slice(-550)})")
                raise RuntimeError("UI condition not reached: "+s[:115]+" ; "+str(info))
            async def hit(name):
                val=json.dumps(name)
                await wait("Array.from(document.querySelectorAll('button,summary')).some(b=>b.textContent.trim()==="+val+")")
                await js("Array.from(document.querySelectorAll('button,summary')).find(b=>b.textContent.trim()==="+val+").click()")
            async def shot(name):
                await js("document.querySelector('.fn-pane')?.scrollIntoView({block:'center'})");await asyncio.sleep(.2)
                snap=await cdp("Page.captureScreenshot",format="png",captureBeyondViewport=False)
                (out/name).write_bytes(base64.b64decode(snap["data"]))
            async def nav(url):
                await cdp("Page.navigate",url=url)
                await wait("document.readyState==='complete'")
            async def enter(boot):
                # The actual launcher opens a fresh document; navigating only between hashes does not boot Glass again.
                await nav("about:blank")
                await nav(origin+"/glass/#code="+boot["code"])
                await wait("!location.hash.includes('code=') && !!document.querySelector('main')")
                await nav("about:blank")
                await nav(origin+"/glass/#/command/page/"+boot["page"])
                await wait("!!document.querySelector('.fn-pane button')")
            async def send():
                await wait("!!document.querySelector('.fn-input')")
                await js("(()=>{const t=document.querySelector('.fn-input');t.value='Append the observed local catalog finding to this page.';t.dispatchEvent(new Event('input',{bubbles:true}));})()")
                await hit("Send")
            await cdp("Page.enable");await cdp("Runtime.enable")
            await cdp("Emulation.setDeviceMetricsOverride",width=1400,height=1000,deviceScaleFactor=1,mobile=False)
            await nav(origin+"/glass/#/command/page/"+a["page"])
            await wait("document.readyState==='complete' && !document.querySelector('.fn-pane') && document.body.innerText.toLowerCase().includes('glass')")
            receipt.append("fresh uncredentialed canonical route does not show the notebook")
            await enter(a);await hit("Enable field notebook");await hit("Attach first agent")
            await wait("!!document.querySelector('.fn-face[src^=\"data:image/svg\"]')")
            first=await js("document.querySelector('.fn-who strong').textContent");avatar=await js("document.querySelector('.fn-face').src")
            await hit("Allow edits for 20 min");await wait("document.querySelector('.fn-policy').innerText.includes('Can append')")
            await send();await wait("document.querySelector('.fn-messages').innerText.includes('Saved: Copper label confirmed')")
            await hit("Recorded agent changes · 1");await wait("document.querySelector('.fn-history').innerText.includes('Added an evidence row')")
            await shot("01-first-agent.png");receipt.append("first scoped native visit saves a real native typed row and attributed receipt through the page")
            # A different gateway OS process, same disk DB. Mint a fresh local session; never reuse live owner auth.
            stop(proc);proc=None;b=await open_gateway(2);assert b["page"]==a["page"];await enter(b)
            await wait("document.querySelector('.fn-who strong')?.textContent==="+json.dumps(first))
            assert await js("document.querySelector('.fn-face').src") == avatar
            await wait("document.querySelector('.fn-policy').innerText.includes('Read only')")
            await hit("Manage agents");await hit("Attach new agent")
            await wait("document.querySelector('.fn-who strong')?.textContent!=="+json.dumps(first)+" && !!document.querySelector('.fn-input')")
            await hit("Allow edits for 20 min");await wait("document.querySelector('.fn-policy').innerText.includes('Can append')")
            await send();await wait("document.querySelector('.fn-messages').innerText.includes('Saved: Binding matches index')")
            if not await js("document.querySelector('.fn-history').open"):await hit("Recorded agent changes · 2")
            await wait("document.querySelectorAll('.fn-change').length===2")
            assert await js("new Set([...document.querySelectorAll('.fn-change strong')].map(e=>e.textContent)).size") == 2
            receipt.append("after an actual gateway process restart the first face and row persist, write authority resets, a distinct native actor reads it and appends a different row")
            await shot("02-after-restart.png")
            await cdp("Emulation.setDeviceMetricsOverride",width=390,height=844,deviceScaleFactor=1,mobile=False)
            await shot("03-phone.png")
            await hit("Copy private link");await wait("document.querySelector('.fn-notice').innerText.match(/Copied|Copy this address/)")
            if await js("!!document.querySelector('.fn-manual')"):
                assert await js("document.querySelector('.fn-manual').value")==origin+"/glass/#/command/page/"+b["page"]
            receipt.append("private-link control supplies the canonical route or accessible copy fallback, no bearer; narrow phone render captured")
            (out/"notebook-browser-proof.json").write_text(json.dumps({"checks":receipt,"pageId":a["page"],"origin":"throwaway loopback",
               "real":["production Glass bundle and authenticated launch/session code","two gateway processes","native AI registry/loop selected-page tools, PageStore, TableStore, disk DB","browser inputs and rendered screens"],
               "notLive":["scripted inference only; no real OpenRouter call","no installed runtime or owner data touched","fixture mounts the production command and Glass routers only; unrelated fleet services not under test"]},indent=2))
            print("PASS "+str(len(receipt))+" front-door groups; output: "+str(out))
        finally:
            if ws:await ws.close()
            stop(br);stop(proc)
if __name__=="__main__":
    p=argparse.ArgumentParser();p.add_argument("--chrome");p.add_argument("--out");p.add_argument("--fixture");p.add_argument("--port",type=int);p.add_argument("--round",type=int);args=p.parse_args()
    if args.fixture:serve(args.fixture,args.port,args.round)
    else:asyncio.run(trial(args.chrome,args.out))
