import test from "node:test";
import assert from "node:assert/strict";
import { avatarUri, localPageLink } from "../.test-dist/workspace/notebookIdentity.js";
test("auth-free deep links keep only the local canonical route", () => {
  const pid="pg_01234abc";
  assert.equal(localPageLink("http://127.0.0.1:8765/glass/?code=discard#discard",pid),"http://127.0.0.1:8765/glass/#/command/page/"+pid);
  for(const origin of ["https://example.invalid","http://localhost.example.invalid","http://owner@localhost:8765"]) assert.throws(()=>localPageLink(origin,pid));
  for(const bad of ["../","pg_OK?code=bad","a@b.com"]) assert.throws(()=>localPageLink("http://localhost:8765",bad));
});
test("Blobatar is static, local, stable and accepts only persistent native actor ids", () => {
 const a="na_111111111111111111111111",b="na_222222222222222222222222";
 assert.equal(avatarUri(a),avatarUri(a));assert.notEqual(avatarUri(a),avatarUri(b));
 assert.match(avatarUri(a),/^data:image\/svg\+xml/);
 const svg=decodeURIComponent(avatarUri(a).split(",").slice(1).join(","));
 assert.doesNotMatch(svg,/<(?:script|animate|image|foreignObject)\b|href=[\"']https?:/i);
 for(const bad of ["owner","Neon Model","someone@example.com","ai_123","Bearer example"]) assert.throws(()=>avatarUri(bad));
});

test("avatar artwork is frozen, inert, deterministic and not a runtime dependency", async () => {
 const fs = await import("node:fs");
 const {NOTEBOOK_PORTRAITS} = await import("../.test-dist/workspace/notebookPortraits.js");
 const pkg=JSON.parse(fs.readFileSync(new URL("../package.json",import.meta.url),"utf8"));
 assert.deepEqual(Object.keys(pkg.dependencies??{}),[]);
 assert.equal(NOTEBOOK_PORTRAITS.length,64); assert.equal(new Set(NOTEBOOK_PORTRAITS).size,64);
 for(const s of NOTEBOOK_PORTRAITS){
   assert.match(s,/^<svg[^>]*viewBox='0 0 100 100'/); assert.match(s,/<\/svg>$/);
   const tags=Array.from(s.matchAll(/<([\w:-]+)/g),m=>m[1]);assert.ok(tags.every(t=>["svg","g","path","circle","ellipse","rect","polygon","line"].includes(t)));
   assert.doesNotMatch(s,/\son\w+\s*=|\bhref\s*=|style\s*=|url\(/i);
 }
 const uid="na_707172737475767778797a7b";assert.ok(!decodeURIComponent(avatarUri(uid)).includes(uid));
});
