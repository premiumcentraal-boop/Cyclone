"""Native page, row and agent integration: offline synthetic owner data and scripted inference only."""
from types import SimpleNamespace
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from cyclone_device_gateway.command.api import create_command_router
from cyclone_device_gateway.command.center import CommandCenter, CommandError
from cyclone_device_gateway.command.notebook import ScopeDenied
from test_command_ai import Contract, FakeRouter, Clock, answer, call
from test_command_ai import ready

def center(path, clock, router=None):
    k={"send":router,"spawn":lambda func:func()} if router else {}
    return CommandCenter(path,Contract(),lambda:[],clock=clock,ai=k)
def action(c,v,name,**args):
    return c.ai._call_tool(v["conversationId"],{"id":"test","name":name,"arguments":args})[0]
def read(c,v):return action(c,v,"notebook_read")
def add(c,v,version,key="case-find-01",finding="Shelf counts agree",**kw):
    return action(c,v,"notebook_add_evidence",version=version,requestKey=key,finding=finding,source="Fictional local catalog A",**kw)
def setup(c):
    p=c.pages.create({"title":"Sample archive"})["id"];c.notebook.enable(p,{})
    return p,c.notebook.visit(p,{})

def test_restart_two_actors_exact_rows_grants_versions_receipts_and_native_calendar(tmp_path):
    path=tmp_path/"command.db";clock=Clock();c=center(path,clock);p,a=setup(c)
    assert a["actor"]["id"].startswith("na_") and a["actor"]["id"]!=a["conversationId"]
    before=read(c,a);assert not before["canWrite"] and "error" in add(c,a,before["version"])
    c.notebook.grant(p,a["visitId"],{"mode":"write20"})
    row=add(c,a,before["version"],day="2026-12-11");assert row["saved"]
    assert add(c,a,before["version"],day="2026-12-11")["replayed"]
    assert "error" in add(c,a,before["version"],finding="different")
    assert "error" in add(c,a,before["version"],key="case-find-02")
    latest=read(c,a); block=action(c,a,"notebook_checkpoint",version=latest["version"],requestKey="checkpoint-01",text="Count the next shelf")
    assert block["saved"] and any(b["id"]==block["target"] for b in c.pages.get(p)["blocks"])
    original=read(c,a)["rows"];assert original[0]["id"]==row["target"]
    st=c.notebook.state(p);tid=st["tableId"];t=c.tables.get(tid)
    assert sum(v["layout"]=="calendar" for v in t["views"])==1
    assert len(st["changes"])==2 and st["changes"][0]["actorId"]==a["actor"]["id"]
    c.notebook.rename(a["actor"]["id"],{"name":"Kite Reader"})
    assert c.notebook.state(p)["changes"][0]["nameAtWrite"]==a["actor"]["name"]
    # New actual CommandCenter on the persisted fixture DB; no reuse of in-memory grants/center.
    c.stop();clock.ms+=86400000;c=center(path,clock)
    assert not read(c,a)["canWrite"]
    a2=c.notebook.visit(p,{"actorId":a["actor"]["id"]});assert a2["actor"]["name"]=="Kite Reader"
    b=c.notebook.visit(p,{}); assert b["actor"]["id"]!=a["actor"]["id"]
    seen=read(c,b);assert seen["rows"]==original and "Count the next shelf" in seen["notes"]
    c.notebook.grant(p,b["visitId"],{"mode":"write20"})
    assert add(c,b,seen["version"],key="other-check-01",finding="A second observation")["saved"]
    assert read(c,b)["rows"][:1]==original and len(c.notebook.state(p)["changes"])==3
    c.stop()

def test_bound_scope_revocation_recovery_and_data_not_authority(tmp_path):
    c=center(tmp_path/"command.db",Clock());p,a=setup(c);q=c.pages.create({"title":"Other private page"})["id"]
    assert "Other private page" not in repr(read(c,a))
    with pytest.raises(ScopeDenied):c.notebook.grant(q,a["visitId"],{"mode":"write20"})
    assert "error" in action(c,a,"notebook_read",pageId=q)
    assert "error" in action(c,a,"read_page",pageId=q)
    assert "error" in action(c,a,"notebook_checkpoint",actorId="owner",text="x")
    c.notebook.grant(p,a["visitId"],{"mode":"write20"}); rev=read(c,a)["version"]
    assert "error" in add(c,a,rev,day="2026-02-31")
    c.notebook.grant(p,a["visitId"],{"mode":"read"});assert "error" in add(c,a,rev)
    c.notebook.grant(p,a["visitId"],{"mode":"write20"});c._clock.ms+=21*60000;assert "error" in add(c,a,rev)
    p2=c.notebook.visit(p,{"actorId":a["actor"]["id"]});assert not read(c,p2)["canWrite"]
    private=c.pages.create({"title":"Other visitor","blocks":[b for b in c.pages.get(p)["blocks"] if b["type"]=="table"]})["id"]
    assert "error" in read(c,a); assert not c.notebook.state(p)["changes"]
    c.stop()

def test_owner_routes_use_existing_auth_loopback_and_scope(tmp_path):
    c=center(tmp_path/"command.db",Clock());p,a=setup(c)
    app=FastAPI();app.include_router(create_command_router(SimpleNamespace(command=c),"fixture-owner"))
    from httpx import ASGITransport, AsyncClient
    import asyncio
    async def probe():
        path=f"/v1/cc/notebooks/{p}";auth={"Authorization":"Bearer fixture-owner"}
        async with AsyncClient(transport=ASGITransport(app=app,client=("127.0.0.1",12345)),base_url="http://127.0.0.1") as x:
            assert (await x.get(path)).status_code==401
            assert (await x.get(path,headers=auth)).status_code==200
            assert (await x.get(path,headers={**auth,"Origin":"http://example.invalid"})).status_code==403
            assert (await x.post(path+"/visits/not-this-visit/grant",json={"mode":"write20"},headers=auth)).status_code==403
            assert (await x.post(path+"/tools/execute",json={},headers=auth)).status_code==404
        async with AsyncClient(transport=ASGITransport(app=app,client=("192.0.2.2",12345)),base_url="http://127.0.0.1") as x:
            assert (await x.get(path,headers=auth)).status_code==403
    asyncio.run(probe());c.stop()

def test_real_agent_loop_limited_tools_verified_write_and_safe_context(tmp_path):
    router=FakeRouter();c=center(tmp_path/"cc.db",Clock(),router);ready(c)
    p,a=setup(c);other=c.pages.create({"title":"Other page label not for a scoped run"})["id"]
    c.notebook.grant(p,a["visitId"],{"mode":"write20"})
    def on_read(payload):
        names={s["function"]["name"] for s in payload["tools"]}
        assert names=={"notebook_read","notebook_add_evidence","notebook_checkpoint"}
        import json
        d=json.loads(payload["messages"][-1]["content"])
        return answer(calls=[call("notebook_add_evidence",{"version":d["version"],"requestKey":"scripted-entry",
                  "finding":"New catalog tab","source":"Fictional local index","day":"2026-12-11"})])
    router.script=[answer(calls=[call("notebook_read",{})]),on_read,answer("I saved the observation.")]
    c.notebook.send(p,a["visitId"],{"text":"Save the observed catalog tab."})
    assert read(c,a)["rows"][0]["finding"]=="New catalog tab"
    assert c.notebook.state(p)["changes"][0]["actorId"]==a["actor"]["id"]
    assert all("Other page label not for a scoped run" not in repr(x) for x in router.chats)
    assert c.ai.get(a["conversationId"])["messages"][-1]["text"]=="I saved the observation."
    assert not c.ai.open_proposals()
    c.stop()
