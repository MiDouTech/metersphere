import {createHash} from 'node:crypto';
import { randomUUID } from 'node:crypto';
import type { ActivitySummary } from './executionFlowTypes.js';
type Client={callNativeTool(name:string,args:Record<string,unknown>):Promise<unknown>};
type Pending={tool:string;args:Record<string,unknown>;category:string};
function unwrap(value:unknown):Record<string,unknown>{
  if(!value||typeof value!=='object')throw Error('FLOW_UNAVAILABLE');
  const r=value as Record<string,unknown>;if(r.isError||r.error)throw Error('FLOW_UNAVAILABLE');
  if(r.structuredContent)return unwrap(r.structuredContent);
  if(r.result&&typeof r.result==='object')return unwrap(r.result);
  if(Array.isArray(r.content)){const text=r.content.find((c:{type?:string})=>c.type==='text');if(text?.text)return unwrap(JSON.parse(text.text));}
  return r;
}
export function createExecutionFlowHost(client:Client,identity:{projectId:string;sessionId:string},capabilities:{activityCoverage:'ACTION_SUMMARY'|'BOUNDARY_ONLY'},options:{persistPending:(request:Pending)=>Promise<void>;onDiagnostic?:(code:string)=>void;timeoutMs?:number;initialSequence?:number;flushIntervalMs?:number}) {
  let sequence=options.initialSequence??0;const queue:ActivitySummary[]=[];
  const timeout=options.timeoutMs??2000;
  function diagnostic(code:string){try{options.onDiagnostic?.(code);}catch{/* Diagnostics cannot interrupt business execution. */}}
  async function softCall(tool:string,args:Record<string,unknown>):Promise<Record<string,unknown>|undefined>{
    let timer:ReturnType<typeof setTimeout>|undefined;
    try{return unwrap(await Promise.race([client.callNativeTool(tool,{...identity,...args}),new Promise<never>((_,reject)=>{timer=setTimeout(()=>reject(Error('FLOW_TIMEOUT')),timeout);})]));}
    catch{let persistTimer:ReturnType<typeof setTimeout>|undefined;try{await Promise.race([options.persistPending({tool,args:{...identity,...args},category:'FLOW_DELIVERY_UNCONFIRMED'}),new Promise<never>((_,reject)=>{persistTimer=setTimeout(()=>reject(Error('FLOW_PENDING_TIMEOUT')),timeout);})]);}catch{diagnostic('FLOW_PENDING_PERSIST_FAILED');}finally{if(persistTimer)clearTimeout(persistTimer);}return undefined;}
    finally{if(timer)clearTimeout(timer);}
  }
  let sending:Promise<boolean>|undefined;
  const gaps=new Map<string,{sequences:number[];at:number}>();
  let overflowAt:number|undefined;
  function confirmed(){const now=Date.now();for(const [key,gap] of gaps)if(now-gap.at>=600000)gaps.delete(key);if(overflowAt!==undefined&&now-overflowAt>=600000)overflowAt=undefined;return gaps.size===0&&overflowAt===undefined;}
  function receiptConfirms(reply:Record<string,unknown>,sequences:number[]){const acknowledged=[...(Array.isArray(reply.acceptedSequences)?reply.acceptedSequences:[]),...(Array.isArray(reply.duplicateSequences)?reply.duplicateSequences:[])];return sequences.every(seq=>acknowledged.includes(seq));}
  function flush():Promise<boolean>{
    if(sending)return sending;
    if(!queue.length)return Promise.resolve(confirmed());
    sending=(async()=>{
      while(queue.length){const events=queue.splice(0,50);const requestId=`flow-activity-${identity.sessionId}-${events[0].sequence}`;const reply=await softCall('metersphere.execution_flow.activity_append',{requestId,events});const sequences=events.map(e=>e.sequence);if(reply&&receiptConfirms(reply,sequences))gaps.delete(requestId);else{gaps.set(requestId,{sequences,at:Date.now()});if(gaps.size>4){overflowAt=Date.now();gaps.delete(gaps.keys().next().value!);}}}
      return confirmed();
    })().finally(()=>{sending=undefined;});
    return sending;
  }
  async function drain():Promise<boolean>{
    let timer:ReturnType<typeof setTimeout>|undefined;
    try{return await Promise.race([flush(),new Promise<false>(resolve=>{timer=setTimeout(()=>resolve(false),timeout*2+10);})]);}finally{if(timer)clearTimeout(timer);}
  }
  const interval=options.flushIntervalMs??30000;
  if(!Number.isFinite(interval)||interval<1||interval>30000)throw Error('Invalid activity flush interval');
  const flushTimer=setInterval(()=>{void flush().catch(()=>diagnostic('FLOW_ACTIVITY_FLUSH_FAILED'));},interval);
  flushTimer.unref();
  return {
    async recordActivity(event:Omit<ActivitySummary,'clientEventId'|'sequence'|'observedAt'>){
      if(capabilities.activityCoverage!=='ACTION_SUMMARY')return;
      if(queue.length>=200){overflowAt=Date.now();diagnostic('FLOW_ACTIVITY_COVERAGE_GAP');return;}
      queue.push({...event,clientEventId:randomUUID(),sequence:++sequence,observedAt:Date.now()});
      if(queue.length>=50)void flush().catch(()=>diagnostic('FLOW_ACTIVITY_FLUSH_FAILED'));
    },
    flush,
    /** Call only after replaying the same persisted request and verifying its native receipt. */
    confirmActivityThrough(throughSequence:number,requestId:string,acknowledgedSequences:number[]){const gap=gaps.get(requestId);if(!gap||!Number.isSafeInteger(throughSequence)||throughSequence>sequence||gap.sequences.some(seq=>seq>throughSequence||!acknowledgedSequences.includes(seq)))return false;gaps.delete(requestId);return true;},
    async close(){clearInterval(flushTimer);await drain();},
    async boundary(boundary:{boundaryId:string;kind:'CASE_END'|'BLOCKED'|'BEFORE_RESUME'|'BEFORE_FINISH';itemKey?:string;progressRevision:number}){
      if(!await drain())return {advice:[],available:false};const result=await softCall('metersphere.execution_flow.boundary',{...boundary,requestId:`boundary-${boundary.boundaryId}`});
      return result?{...result,advice:Array.isArray(result.advice)?result.advice.slice(0,1):[],available:true}:{advice:[],available:false};
    },
    async respond(advice:{id:string;revision:number},outcome:'APPLIED'|'DEFERRED'|'DISMISSED',reasonCategory:string,reason:string){return softCall('metersphere.execution_flow.advice_respond',{adviceId:advice.id,expectedRevision:advice.revision,requestId:`response-${advice.id}`,outcome,reasonCategory,reason});},
    async suspend(args:Record<string,unknown>){return unwrap(await client.callNativeTool('metersphere.execution_flow.transition',{...identity,...args,to:'SUSPENDED'}));},
    async resume(args:Record<string,unknown>){return unwrap(await client.callNativeTool('metersphere.execution_flow.transition',{...identity,...args,from:'SUSPENDED',to:'READY'}));},
    async reviewBeforeFinish(){await drain();return unwrap(await client.callNativeTool('metersphere.execution_flow.completion_review',{...identity,requestId:`finish-review-${randomUUID()}`}));},
    get nextSequence(){return sequence+1;},
  };
}

/** Use as executor.event requestKey with type OBSERVATION / stage FLOW. */
export function flowObservationRequestId(sessionId:string,itemKey:string,stepKey:string,purpose:'STEP_RESULT'|'RECOVERY'|'RECONCILE'|'ACTIVITY'):string {
 return 'flow-observe-'+createHash('sha256').update(JSON.stringify({itemKey,purpose,sessionId,stepKey})).digest('hex');
}
