/** Static, locally built MIT portraits. Opaque native identity and owner-visible name, not the picture, identify a worker. */
import { NOTEBOOK_PORTRAITS } from "./notebookPortraits.js";
export function avatarUri(actorId: string): string {
  if (!/^na_[a-f0-9]{24}$/.test(actorId)) throw new Error("Unrecognized native agent identity.");
  let h=2166136261;
  for (const c of actorId.slice(3)) h=Math.imul(h^c.charCodeAt(0),16777619)>>>0;
  // 64 inert geometries x 16 preselected body shades. Possible visual collisions never merge identities.
  const svg=NOTEBOOK_PORTRAITS[h%NOTEBOOK_PORTRAITS.length];
  const shades=["#8fc7c1","#b2b7ea","#ffc4ab","#a6cbe8","#ccb4ea","#aaca92","#e4aabc","#eac78d","#8fb7d2","#bda9d1","#bad2aa","#e5bba0","#e7adca","#a1caba","#c7bd98","#aebee3"];
  const colored=svg.replace(/<g fill='#[0-9a-f]{6}'/i,"<g fill='"+shades[(h>>>9)%shades.length]+"'");
  return "data:image/svg+xml;charset=utf-8,"+encodeURIComponent(colored);
}
export function localPageLink(origin: string, pageId: string): string {
  const u = new URL(origin);
  if (!/^pg_[A-Za-z0-9_-]+$/.test(pageId) || !["127.0.0.1", "localhost", "[::1]"].includes(u.hostname)
      || !["http:", "https:"].includes(u.protocol) || u.username || u.password) throw new Error("Copy links from local Glass on this PC.");
  return new URL("/glass/#/command/page/" + encodeURIComponent(pageId), u.origin).href;
}
