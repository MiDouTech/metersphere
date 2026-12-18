import { open } from "node:fs/promises";
import { z } from "zod";

const number = z.number().finite().nonnegative().max(1e9);
const count = number.int();
const hash = z.string().regex(/^[a-f0-9]{64}$/);
const scope = z.object({
  requirements: hash, environment: hash, cases: hash, knownDefects: hash, verification: hash,
}).strict();
const duration = number.max(1e7).refine(n => n === Math.round(n * 1000) / 1000);
const minutes = z.object({
  reading: duration, design: duration, preparation: duration, intervention: duration,
  review: duration, diagnosis: duration, reporting: duration, maintenance: duration,
}).strict();
const execution = z.object({
  pageReads:count, repeatedReads:count, dataNeeds:count, dataPrepared:count,
  checkedActions:count, deviations:count,
}).strict().refine(e => e.repeatedReads<=e.pageReads && e.dataPrepared<=e.dataNeeds && e.deviations<=e.checkedActions);
const run = z.object({
  execution:execution.optional(),
  scope, minutes, wallMinutes: number.positive(), executorMinutes: number,
  modelCost: number, dataCost: number, takeovers: count,
  total: count.positive(), skipped: count, blocked: count, undecided: count,
  rules: count.positive(), covered: count, known: count, detected: count,
  falsePositives: count, escaped: count.nullable(), evidenced: count,
}).strict().refine(r => r.covered <= r.rules && r.detected <= r.known && r.evidenced <= r.total
  && r.blocked + r.skipped + r.undecided <= r.total && (!r.takeovers || r.minutes.intervention > 0));
const pair = z.object({
  id: z.string().regex(/^[a-zA-Z0-9_-]{1,64}$/),
  kind: z.enum(["ONBOARDING", "REGRESSION", "DEVICE"]), baseline: run, candidate: run,
}).strict();
const dataset = z.object({
  currency: z.string().regex(/^[A-Z]{3}$/), pairs: z.array(pair).min(1).max(1000),
}).strict().refine(d => new Set(d.pairs.map(p => p.id)).size === d.pairs.length);
type Run = z.infer<typeof run>;
const total = (values: number[]) => values.reduce((a,b) => a+b, 0);
const labor = (r: Run) => total(Object.values(r.minutes).map(n => Math.round(n * 1000))) / 1000;

function issues(a: Run, b: Run) {
  const reasons: string[] = [];
  if (JSON.stringify(a.scope) !== JSON.stringify(b.scope) || a.total !== b.total ||
      a.rules !== b.rules || a.known !== b.known) reasons.push("SCOPE_MISMATCH");
  if ([a,b].some(r => r.skipped || r.blocked || r.undecided)) reasons.push("INCOMPLETE");
  if ([a,b].some(r => r.evidenced !== r.total)) reasons.push("EVIDENCE_GAP");
  if (a.escaped === null || b.escaped === null) reasons.push("FOLLOW_UP_PENDING");
  else if (b.escaped > a.escaped) reasons.push("MORE_ESCAPES");
  if (b.covered < a.covered || b.detected < a.detected || b.falsePositives > a.falsePositives)
    reasons.push("QUALITY_REGRESSION");
  if (labor(a) === 0 || labor(b) === 0) reasons.push("ZERO_LABOR");
  const x=a.execution, y=b.execution;
  if (!!x!==!!y) reasons.push("EXECUTION_METRICS_MISSING");
  if (x && y) {
    if (x.dataNeeds!==y.dataNeeds || x.checkedActions!==y.checkedActions) reasons.push("EXECUTION_SCOPE_MISMATCH");
    if (y.deviations>x.deviations || y.dataPrepared<x.dataPrepared) reasons.push("EXECUTION_REGRESSION");
  }
  return reasons;
}

function distribution(values: number[]) {
  const sorted = [...values].sort((a,b) => a-b);
  const mid = Math.floor(sorted.length/2);
  return { total: total(sorted), median: sorted.length % 2 ? sorted[mid] : (sorted[mid-1]+sorted[mid])/2,
    p95: sorted[Math.ceil(sorted.length * 0.95)-1] };
}
function describe(runs: Run[]) {
  const rows=runs.flatMap(r=>r.execution ? [r.execution] : []);
  const aggregate=(key:keyof z.infer<typeof execution>)=>total(rows.map(r=>r[key]));
  const rate=(a:number,b:number)=>b===0?null:a/b;
  const reads=aggregate("pageReads"), needs=aggregate("dataNeeds"), actions=aggregate("checkedActions");
  const repeated=aggregate("repeatedReads"), prepared=aggregate("dataPrepared"), deviations=aggregate("deviations");
  const sum = (key: "modelCost"|"dataCost"|"executorMinutes"|"takeovers") => total(runs.map(r => r[key]));
  return { execution:rows.length===runs.length ? {
      pageReads:reads, repeatedReads:repeated, repeatedReadRate:rate(repeated,reads),
      dataNeeds:needs, dataPrepared:prepared, preparationRate:rate(prepared,needs),
      checkedActions:actions, deviations, deviationRate:rate(deviations,actions),
    } : null,
    laborMinutes: distribution(runs.map(labor)), wallMinutes: distribution(runs.map(r => r.wallMinutes)),
    modelCost: sum("modelCost"), dataCost: sum("dataCost"), executorMinutes: sum("executorMinutes"),
    takeovers: sum("takeovers") };
}

export function compareBenchmark(input: unknown) {
  const {currency,pairs} = dataset.parse(input);
  return { currency, groups: [...new Set(pairs.map(p => p.kind))].map(kind => {
    const values = pairs.map((p,i) => ({...p, row: i+1})).filter(p => p.kind === kind);
    const blocked = values.map(p => ({row:p.row, reasons:issues(p.baseline,p.candidate)}))
      .filter(item => item.reasons.length);
    const baseline = describe(values.map(p => p.baseline));
    const candidate = describe(values.map(p => p.candidate));
    // Keep every pair. Never remove a difficult sample to improve the reported ratio.
    const ticks = (r: Run) => Math.round(labor(r) * 1000);
    const factor = blocked.length ? null : total(values.map(p => ticks(p.baseline))) / total(values.map(p => ticks(p.candidate)));
    return {kind, samples: values.length, blocked, baseline, candidate, factor,
      observed100x: factor === null ? null : factor >= 100};
  }) };
}

export async function benchmarkCommand(file: string, out: (s:string)=>void, err: (s:string)=>void) {
  let stage = "READ";
  try {
    const handle = await open(file, "r");
    let data: Buffer;
    try {
      const info = await handle.stat();
      if (!info.isFile() || info.size > 4 * 1024 * 1024) throw Error();
      data = Buffer.alloc(info.size + 1);
      let offset = 0;
      while (offset < data.length) {
        const r = await handle.read(data, offset, data.length-offset, offset);
        if (!r.bytesRead) break;
        offset += r.bytesRead;
      }
      if (offset !== info.size) throw Error();
      data = data.subarray(0,offset);
    } finally { await handle.close(); }
    stage = "VALIDATE";
    const report = compareBenchmark(JSON.parse(new TextDecoder("utf-8",{fatal:true}).decode(data)));
    out(JSON.stringify(report));
    return 0;
  } catch {
    err(JSON.stringify({time:new Date().toISOString(),stage,code:"BENCHMARK_INVALID",
      message:"请核对本机 UTF-8 文件、配对样本和工时字段，文件上限 4 MB。"}));
    return 1;
  }
}
