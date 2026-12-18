import { createHash, randomUUID } from "node:crypto";
import { lstat, mkdir, readFile, rename, unlink, writeFile } from "node:fs/promises";
import { homedir } from "node:os";
import { isAbsolute, join } from "node:path";
import { setTimeout as wait } from "node:timers/promises";
import { z } from "zod";
import type { readAdvice } from "./preparationRecipe.js";

const hash = z.string().regex(/^[a-f0-9]{64}$/);
const duration = z.number().int().positive().max(86400000);
export const reportedFeedback = z.object({
  route:z.enum(["UI","DATABASE"]), id:z.string().min(1).max(64), version:z.number().int().positive().safe(),
  evidenceHash:hash, elapsedMs:duration, outcome:z.enum(["CONFIRMED","FAILED"]),
}).strict();
const sample = z.object({
  scope:hash, event:hash, at:z.number().int().positive().safe(), elapsedMs:duration,
  outcome:z.enum(["CONFIRMED","FAILED"]), source:z.enum(["BATCH_READBACK","OPERATOR_REPORTED"]),
}).strict();
type Sample = z.infer<typeof sample>;
type Advice = ReturnType<typeof readAdvice>;
type Context = {serviceUrl:string; userId:string; projectId:string; environmentId:string; recipeKey:string; quantity:number};
type Method = {id:string; version:number; route:string};
const digest = (...parts:unknown[]) => createHash("sha256").update(JSON.stringify(parts)).digest("hex");
const scope = (c:Context,m:Method) => digest(c.serviceUrl,c.userId,c.projectId,c.environmentId,c.recipeKey,
  c.quantity,m.route,m.id,m.version);
const ttl = 30*86400000;
const limit = 512;

async function directory(write:boolean) {
  const root = process.env.MS_DATA_PREP_ROOT || homedir();
  if (!isAbsolute(root) || !(await lstat(root)).isDirectory()) throw Error();
  const dir = join(root,".msp-preparation-v1");
  if (write) await mkdir(dir,{recursive:true,mode:0o700});
  const info = await lstat(dir);
  if (!info.isDirectory() || process.getuid && (info.uid!==process.getuid() || (info.mode & 0o077))) throw Error();
  return dir;
}

async function load(dir:string) {
  const file=join(dir,"samples.json");
  try {
    const info=await lstat(file);
    if (!info.isFile() || info.size>256*1024) throw Error();
    const rows=z.array(sample).max(limit).parse(JSON.parse(await readFile(file,"utf8")));
    const now=Date.now();
    if (new Set(rows.map(x=>x.event)).size!==rows.length || rows.some(x=>x.at>now)) throw Error();
    return rows.filter(x=>now-x.at<ttl);
  } catch (e) {
    if ((e as NodeJS.ErrnoException).code==="ENOENT") return [];
    throw e;
  }
}

function warning(stage:string,error:unknown) {
  const code=(error as NodeJS.ErrnoException)?.code;
  const reason=code && ["EACCES","EPERM","ENOSPC","EEXIST","ENOENT"].includes(code) ? code : "INVALID_STORE";
  console.error(JSON.stringify({time:new Date().toISOString(),code:"PREPARATION_FEEDBACK_UNAVAILABLE",stage,reason}));
}

// The lock serializes CLI and MCP processes. Readers see only complete snapshots.
export async function observe(c:Context,m:Method,eventId:string,elapsedMs:number,outcome:Sample["outcome"]) {
  const source=m.route==="BATCH_API" ? "BATCH_READBACK" : "OPERATOR_REPORTED";
  try {
    const dir=await directory(true);
    const lock=join(dir,"writer.lock");
    for (let i=0;;i++) {
      try { await writeFile(lock,"",{flag:"wx",mode:0o600}); break; }
      catch (e) {
        if ((e as NodeJS.ErrnoException).code!=="EEXIST" || i===10) throw e;
        await wait(20);
      }
    }
    try {
      const rows=await load(dir);
      const row=sample.parse({scope:scope(c,m),event:digest(c.serviceUrl,c.userId,c.projectId,c.environmentId,source,eventId),at:Date.now(),elapsedMs,outcome,source});
      const prior=rows.find(x=>x.event===row.event);
      if (prior) return prior.scope===row.scope && prior.outcome===outcome &&
        (source==="BATCH_READBACK" || prior.elapsedMs===elapsedMs) ? "DUPLICATE" : "CONFLICT";
      const tmp=join(dir,randomUUID()+".tmp");
      try {
        await writeFile(tmp,JSON.stringify([...rows,row].slice(-limit)),{flag:"wx",mode:0o600});
        await rename(tmp,join(dir,"samples.json"));
      } catch (error) {
        await unlink(tmp).catch(()=>{});
        throw error;
      }
      return "RECORDED";
    } finally { await unlink(lock); }
  } catch(error) {
    warning("RECORD",error);
    return "UNAVAILABLE";
  }
}

export async function rankLocal(c:Context,advice:Advice) {
  let rows:Sample[];
  try { rows=await load(await directory(false)); }
  catch(error) {
    if ((error as NodeJS.ErrnoException).code!=="ENOENT") warning("RANK",error);
    return advice;
  }
  const candidates=advice.candidates.map(item=>{
    const {id,version,recipe:{route},estimatedSeconds}=item;
    const key=scope(c,{id,version,route});
    const source=route==="BATCH_API" ? "BATCH_READBACK" : "OPERATOR_REPORTED";
    const recent=rows.filter(x=>x.scope===key && x.source===source).slice(-20);
    const times=recent.filter(x=>x.outcome==="CONFIRMED").map(x=>x.elapsedMs).sort((a,b)=>a-b);
    const failures=recent.length-times.length;
    const medianMs=times.length ? (times[Math.floor((times.length-1)/2)]+times[Math.floor(times.length/2)])/2 : undefined;
    // Shrink sparse samples towards the operator estimate. A quick failure is never a speedup.
    const prior=source==="BATCH_READBACK" ? 2 : 6;
    const observed=medianMs===undefined ? estimatedSeconds : Math.max(estimatedSeconds/4,Math.min(estimatedSeconds*4,medianMs/1000));
    const cost=(prior*estimatedSeconds+times.length*observed)/(prior+times.length);
    const adjustedSeconds=recent.length<2 ? estimatedSeconds :
      Math.round(cost*(1+failures/(prior+times.length))*100)/100;
    return {...item,adjustedSeconds,experience:{source,samples:recent.length,failures,medianMs}};
  });
  if (!candidates.some(x=>x.experience.samples)) return advice;
  candidates.sort((a,b)=>a.adjustedSeconds-b.adjustedSeconds);
  return {...advice,candidates,suggestedRoute:candidates[0].recipe.route,
    basis:candidates.some(x=>x.experience.samples>=2) ? "LOCAL_FEEDBACK" : advice.basis};
}