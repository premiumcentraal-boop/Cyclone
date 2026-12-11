/** Optional art-authoring tool. NOT part of the application build; no network or private input. */
import fs from "node:fs";
import path from "node:path";
import {fileURLToPath,pathToFileURL} from "node:url";
const root=path.dirname(path.dirname(fileURLToPath(import.meta.url))),source=process.argv[2];
if(!source)throw Error("Supply a separately obtained local copy of the exact reviewed MIT blobatar 2.7.0 package.");
const pkg=JSON.parse(fs.readFileSync(path.join(source,"package.json"),"utf8"));
if(pkg.name!=="blobatar"||pkg.version!=="2.7.0")throw Error("Wrong local art-authoring source.");
const {blobatarUri}=await import(pathToFileURL(path.resolve(source,"dist/uri.js")).href);
const portrait=[];for(let i=0;i<64;i++){const u=blobatarUri("cyclone-notebook-portrait:v1:"+i);const svg=decodeURIComponent(u.slice(u.indexOf(",")+1));
 if(svg.length>2700||!svg.startsWith("<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 100 100'>")||!svg.endsWith("</svg>")||/\son\w+\s*=|\bhref\s*=|style\s*=|url\(/i.test(svg)||[...svg.matchAll(/<([\w:-]+)/g)].some(t=>!["svg","g","path","circle","ellipse","rect","polygon","line"].includes(t[1])))throw Error("Unexpected active or external portrait markup.");portrait.push(svg);}
if(new Set(portrait).size!==64)throw Error("Expected distinct static portrait designs.");
const text="/** Generated inert SVG artwork. MIT Blobatar 2.7.0 by Alain; see public/blobatar-LICENSE.txt. No runtime library. */\nexport const NOTEBOOK_PORTRAITS = [\n"+portrait.map(s=>"  "+JSON.stringify(s)+",").join("\n")+"\n] as const;\n";fs.writeFileSync(path.join(root,"src/workspace/notebookPortraits.ts"),text);
