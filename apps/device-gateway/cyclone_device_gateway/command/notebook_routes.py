"""Owner UI routes only: same existing bearer, loopback transport and matching browser origin.
There is deliberately no posted tool-call endpoint, no connect/import/export and no page capability in a URL.
"""
from ipaddress import ip_address
from typing import Any
from urllib.parse import urlsplit
from fastapi import APIRouter, Depends, HTTPException, Request
from .center import CommandError
from .notebook import RevisionConflict, ScopeDenied

def notebook_router(cc, auth):
    def local(req: Request):
        try:
            peer=ip_address(req.client.host)
            host=urlsplit("//"+req.headers["host"])
            allowed=host.hostname in ("localhost","127.0.0.1","::1") and not host.username and not host.password
            origin=req.headers.get("origin")
            if origin:
                u=urlsplit(origin)
                allowed=allowed and u.scheme==req.url.scheme and u.netloc.lower()==host.netloc.lower() and u.path in ("","/")
            if not peer.is_loopback or not allowed: raise ValueError()
        except (ValueError, KeyError, AttributeError):
            raise HTTPException(403,"A local authenticated Glass session is required.") from None
    r=APIRouter(prefix="/v1/cc/notebooks",dependencies=[Depends(auth),Depends(local)])
    def act(fn):
        try:return fn()
        except ScopeDenied as e:raise HTTPException(403,{"code":"PAGE_SCOPE","message":str(e)}) from e
        except RevisionConflict as e:raise HTTPException(409,{"code":"NOTEBOOK_CHANGED","message":str(e)}) from e
        except CommandError as e:raise HTTPException(400,{"code":"NOTEBOOK_REQUEST","message":str(e)}) from e
    @r.get("/{pid}")
    def state(pid:str): return act(lambda:cc().notebook.state(pid))
    @r.post("/{pid}/enable")
    def enable(pid:str,body:dict[str,Any]): return act(lambda:cc().notebook.enable(pid,body))
    @r.post("/{pid}/visits")
    def visit(pid:str,body:dict[str,Any]): return act(lambda:cc().notebook.visit(pid,body))
    @r.post("/{pid}/visits/{vid}/grant")
    def grant(pid:str,vid:str,body:dict[str,Any]): return act(lambda:cc().notebook.grant(pid,vid,body))
    @r.post("/{pid}/visits/{vid}/message")
    def send(pid:str,vid:str,body:dict[str,Any]): return act(lambda:cc().notebook.send(pid,vid,body))
    @r.post("/actors/{aid}/rename")
    def rename(aid:str,body:dict[str,Any]): return act(lambda:cc().notebook.rename(aid,body))
    return r
