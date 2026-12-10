import {randomUUID,createHash} from 'node:crypto';
import {isDeepStrictEqual} from 'node:util';
type Schema={type?:string;properties?:Record<string,Schema>;required?:string[];additionalProperties?:boolean;items?:Schema;enum?:unknown[];minLength?:number;maxLength?:number;minimum?:number;maximum?:number;minItems?:number;maxItems?:number};
export interface CompositionContract {version:'1.0';inputSchema:Schema;outputSchema:Schema;effects:'READ_ONLY'|'BUSINESS_WRITE';resume:'REEXECUTE_READ_ONLY'|'RECONCILE_REQUIRED'|'MANUAL';checkpointKeys:string[];coveredAssertionKeys:string[]}
export interface FixedPackage {versionId:string;bundleHash:string;compositionContract?:CompositionContract}
export interface CompositionNode {nodeKey:string;versionId:string;bundleHash:string;dependsOn:string[];inputBindings:Record<string,{literal?:unknown;from?:string;pointer?:string}>;assertionKeys:string[]}
export interface Composition {nodes:CompositionNode[];requiredAssertionKeys:string[]}
export type OutputIndex=Record<string,unknown>;
export type NodeState={status:'PREPARED'|'UNKNOWN'|'CONFIRMED'|'BLOCKED'|'FAILED';operationKey:string;versionId:string;bundleHash:string;compositionHash:string;sideEffect:boolean;failureStage?:string;errorCategory?:string;failedAt?:number;rootType?:string;dispatched?:boolean;reconciliationRef?:string;resolution?:'CONFIRMED_EXECUTED'|'CONFIRMED_NOT_EXECUTED';outputRef?:string;outputHash?:string;checkpointKey?:string;assertionResults?:Record<string,boolean>};
export type CompositionProgress={schemaVersion:'execution-composition.v1';compositionKey:string;compositionHash:string;nodes:Record<string,NodeState>;actions:{operationKey:string;sideEffect:boolean;status:string;nodeKey?:string;compositionKey?:string;reconciliationRef?:string;resolution?:string}[]};
export interface PackageRunContext {operationKey:string;nodeKey:string;sourceKey:string;compositionKey:string;compositionHash:string;checkpointKeys:string[]}
export interface CompositionContext {
  sourceKey:string;compositionKey:string;operationKeys?:Record<string,string>;composition:Composition;packages:Record<string,FixedPackage>;outputs:OutputIndex;states:Record<string,NodeState>;
  checkpoint:(progress:CompositionProgress)=>Promise<void>;
  /** Authorized storage saves permitted references only; never raw outputs in progress. */
  persistOutput?:(nodeKey:string,output:unknown)=>Promise<string>;
  readOutput?:(reference:string)=>Promise<unknown>;
  loadFixed:(versionId:string,expectedHash:string)=>Promise<(context:PackageRunContext,input:Record<string,unknown>,signal:AbortSignal)=>Promise<{output:unknown;assertionResults:Record<string,boolean>}>>;
}
function canonical(value:unknown):unknown {if(Array.isArray(value))return value.map(canonical);if(value&&typeof value==='object')return Object.fromEntries(Object.entries(value).sort(([a],[b])=>a<b?-1:a>b?1:0).map(([k,v])=>[k,canonical(v)]));return value;}
function safeRoot(error:unknown):string {const name=error&&typeof error==='object'&&'name' in error?String(error.name):'OTHER';return ['Error','TypeError','RangeError','AbortError','TimeoutError'].includes(name)?name:'OTHER';}
function isGlobalStop(error:unknown):boolean {const code=error&&typeof error==='object'&&'code' in error?String(error.code):'';return ['TOKEN_EXPIRED','TOKEN_REVOKED','AUTHENTICATION_REQUIRED','LEASE_LOST','SOURCE_IDENTITY_CHANGED'].includes(code);}
export function toCompositionProgress(states:Record<string,NodeState>,compositionHash:string,compositionKey:string):CompositionProgress {
 const fields=new Set(['status','operationKey','versionId','bundleHash','compositionHash','sideEffect','outputRef','outputHash','checkpointKey','assertionResults','dispatched','reconciliationRef','resolution','failureStage','errorCategory','failedAt','rootType']);
 const nodes=Object.fromEntries(Object.entries(states).map(([key,state])=>[key,Object.fromEntries(Object.entries(state).filter(([field])=>fields.has(field)))])) as Record<string,NodeState>;
 return {schemaVersion:'execution-composition.v1',compositionKey,compositionHash,nodes:structuredClone(nodes),actions:Object.entries(nodes).map(([nodeKey,s])=>({operationKey:s.operationKey,sideEffect:s.sideEffect,status:s.status,nodeKey,compositionKey,...(s.dispatched!==undefined?{dispatched:s.dispatched}:{}),...(s.reconciliationRef?{reconciliationRef:s.reconciliationRef,resolution:s.resolution}:{})}))};
}
/** Pass the entire envelope to the existing owned/CAS progress service. No business retries. */
function progressReply(value:unknown):Record<string,unknown>{
 if(!value||typeof value!=='object')throw Error('PROGRESS_RESPONSE_INVALID');const r=value as Record<string,unknown>;
 if(r.isError||r.error)throw Error('PROGRESS_REQUEST_FAILED');if(r.structuredContent)return progressReply(r.structuredContent);if(r.result)return progressReply(r.result);
 if(Array.isArray(r.content)){const c=r.content.find((v:{type?:string})=>v.type==='text');if(c?.text)return progressReply(JSON.parse(c.text));}return r;
}
export function readCompositionProgress(state:Record<string,unknown>,key:string):CompositionProgress|undefined {
 const groups=state.executionCompositions;if(groups&&typeof groups==='object'&&Object.hasOwn(groups,key))return (groups as Record<string,CompositionProgress>)[key];
 const candidate=(state.executionComposition??state) as Partial<CompositionProgress>;return candidate.schemaVersion==='execution-composition.v1'&&candidate.compositionKey===key?candidate as CompositionProgress:undefined;
}
export function createCompositionProgressWriter(client:{callNativeTool(name:string,args:Record<string,unknown>):Promise<unknown>},identity:{projectId:string;sourceType:'TASK'|'EXTERNAL_SESSION';sourceId:string;ownerKey?:string;leaseId?:string;leaseToken?:string},initialRevision:number){
 let revision=initialRevision;let previous:Record<string,unknown>|undefined;let pending:{requestId:string;expectedRevision:number;state:CompositionProgress}|undefined;
 return async(state:CompositionProgress)=>{
  if(!previous){const current=progressReply(await client.callNativeTool('metersphere.execution_progress.get',{projectId:identity.projectId,sourceType:identity.sourceType,sourceId:identity.sourceId}));if(current.revision!==revision)throw Error('PROGRESS_REVISION_CHANGED');previous=(current.state??{}) as Record<string,unknown>;}
  const priorComposition=readCompositionProgress(previous,state.compositionKey);const owned=new Set(Object.values(priorComposition?.nodes??{}).map(node=>node.operationKey));
  for(const action of (previous.actions??[]) as {operationKey:string;sideEffect:boolean;status:string}[])if(owned.has(action.operationKey)&&action.sideEffect&&action.status!=='CONFIRMED'&&(priorComposition?.compositionHash!==state.compositionHash||!state.actions.some(next=>next.operationKey===action.operationKey)))throw Error('UNKNOWN_OPERATION_RECONCILIATION_REQUIRED');
  if(pending&&JSON.stringify(pending.state)!==JSON.stringify(state))throw Error('PROGRESS_WRITE_UNCONFIRMED');
  pending??={requestId:randomUUID(),expectedRevision:revision,state:structuredClone(state)};
  const actions=new Map(((previous.actions??[]) as {operationKey:string}[]).map(a=>[a.operationKey,a]));for(const action of state.actions)actions.set(action.operationKey,action);
  const merged:Record<string,unknown>={...previous,executionComposition:structuredClone(state),actions:[...actions.values()]};delete merged.executionCompositions;
  const raw=progressReply(await client.callNativeTool('metersphere.execution_progress.save',{...identity,...pending,state:merged}));
  if(typeof raw.revision!=='number'||raw.revision!==revision+1)throw Error('PROGRESS_WRITE_UNCONFIRMED');revision=raw.revision;previous={...structuredClone(merged),executionCompositions:{...((previous.executionCompositions??{}) as Record<string,unknown>),[state.compositionKey]:structuredClone(state)}};pending=undefined;
 };
}
const allowed=new Set(['type','properties','required','additionalProperties','items','enum','minLength','maxLength','minimum','maximum','minItems','maxItems']);
export function validateSchemaDefinition(s:Schema,depth=0):boolean {
  if(!s||typeof s!=='object'||Array.isArray(s)||depth>12||Object.keys(s).some(k=>!allowed.has(k)))return false;
  if(!['object','array','string','number','integer','boolean'].includes(s.type??''))return false;
  if(s.properties&&Object.values(s.properties).some(p=>!validateSchemaDefinition(p,depth+1)))return false;
  if(Object.hasOwn(s,'items')&&!validateSchemaDefinition(s.items!,depth+1))return false;
  if(Object.hasOwn(s,'properties')&&(!s.properties||typeof s.properties!=='object'||Array.isArray(s.properties)||Object.keys(s.properties).length>100))return false;
  if(Object.hasOwn(s,'required')&&(!Array.isArray(s.required)||s.required!.length>100||new Set(s.required).size!==s.required!.length||s.required!.some(k=>typeof k!=='string'||!Object.hasOwn(s.properties??{},k))))return false;
  if(s.additionalProperties!==undefined&&typeof s.additionalProperties!=='boolean')return false;
  if(Object.hasOwn(s,'enum')&&(!Array.isArray(s.enum)||!s.enum!.length||s.enum!.length>100))return false;
  for(const key of ['minLength','maxLength','minItems','maxItems'] as const)if(s[key]!==undefined&&(!Number.isInteger(s[key])||s[key]!<0))return false;
  for(const key of ['minimum','maximum'] as const)if(s[key]!==undefined&&(typeof s[key]!=='number'||!Number.isFinite(s[key])))return false;
  for(const [min,max] of [['minLength','maxLength'],['minItems','maxItems'],['minimum','maximum']] as const)if(s[min]!==undefined&&s[max]!==undefined&&s[min]!>s[max]!)return false;
  return true;
}
export function matchesSchema(s:Schema,value:unknown):boolean {
  if(!validateSchemaDefinition(s))return false;
  if(s.enum&&!s.enum.some(x=>isDeepStrictEqual(x,value)))return false;
  if(s.type==='object') {
    if(!value||typeof value!=='object'||Array.isArray(value))return false;
    const obj=value as Record<string,unknown>;
    return !(s.required??[]).some(k=>!Object.hasOwn(obj,k)) && Object.keys(obj).every(k=>s.properties?.[k]?matchesSchema(s.properties[k],obj[k]):s.additionalProperties!==false);
  }
  if(s.type==='array')return Array.isArray(value)&&value.length>=(s.minItems??0)&&value.length<=(s.maxItems??100000)&&(!s.items||value.every(v=>matchesSchema(s.items!,v)));
  if(s.type==='string')return typeof value==='string'&&value.length>=(s.minLength??0)&&value.length<=(s.maxLength??500000);
  if(s.type==='boolean')return typeof value==='boolean';
  return typeof value==='number'&&Number.isFinite(value)&&(s.type!=='integer'||Number.isInteger(value))&&value>=(s.minimum??-Infinity)&&value<=(s.maximum??Infinity);
}
export function validateComposition(c:Composition,packages:Record<string,FixedPackage>):string[] {
  const errors:string[]=[];if(!c.nodes?.length||c.nodes.length>100)return ['Composition must contain 1..100 nodes'];
  const keys=new Set(c.nodes.map(n=>n.nodeKey));if(keys.size!==c.nodes.length)errors.push('Duplicate node identity');
  const visited=new Set<string>(),active=new Set<string>();
  const visit=(key:string)=>{if(active.has(key)){errors.push('Dependency cycle');return;}if(visited.has(key))return;active.add(key);const n=c.nodes.find(x=>x.nodeKey===key);for(const dep of n?.dependsOn??[]){if(!keys.has(dep))errors.push('Missing dependency');else visit(dep);}active.delete(key);visited.add(key);};
  for(const n of c.nodes){visit(n.nodeKey);const p=packages[n.versionId],contract=p?.compositionContract;
    if(!contract){errors.push('Explicit composition contract required');continue;}
    if(p.versionId!==n.versionId||p.bundleHash!==n.bundleHash||!/^[a-f0-9]{64}$/.test(n.bundleHash))errors.push('Fixed package hash mismatch');
    if(contract.version!=='1.0'||!validateSchemaDefinition(contract.inputSchema)||!validateSchemaDefinition(contract.outputSchema))errors.push('Unsupported contract schema');
    if(!['READ_ONLY','BUSINESS_WRITE'].includes(contract.effects)||!['REEXECUTE_READ_ONLY','RECONCILE_REQUIRED','MANUAL'].includes(contract.resume)||contract.effects==='BUSINESS_WRITE'&&contract.resume==='REEXECUTE_READ_ONLY')errors.push('Unsafe resume contract');
    if(n.assertionKeys.some(k=>!contract.coveredAssertionKeys.includes(k)))errors.push('Node assertion not supported');
    for(const b of Object.values(n.inputBindings))if(b.from&&!n.dependsOn.includes(b.from))errors.push('Binding must reference an explicit dependency');
  }
  if(c.requiredAssertionKeys.some(k=>!c.nodes.some(n=>n.assertionKeys.includes(k))))errors.push('Scenario assertions are not fully covered');
  return errors;
}
export function resolveBindings(node:CompositionNode,outputs:OutputIndex):Record<string,unknown> {
  const result:Record<string,unknown>={};
  for(const [key,binding] of Object.entries(node.inputBindings)) {
    if(['__proto__','constructor','prototype'].includes(key))throw Error('Invalid binding key');
    if(Object.hasOwn(binding,'literal')&&!binding.from)result[key]=binding.literal;
    else if(binding.from&&typeof binding.pointer==='string'&&!Object.hasOwn(binding,'literal')){
      let value=outputs[binding.from];const pointer=binding.pointer;
      if(pointer!==''&&!pointer.startsWith('/'))throw Error('Invalid JSON pointer');
      for(const part of pointer===''?[]:pointer.substring(1).split('/').map(k=>k.replace(/~1/g,'/').replace(/~0/g,'~'))){
        if(['__proto__','constructor','prototype'].includes(part)||!value||typeof value!=='object'||!Object.hasOwn(value,part))throw Error('Missing dependency output');
        value=(value as Record<string,unknown>)[part];
      }
      if(value===undefined)throw Error('Missing dependency output');result[key]=value;
    } else throw Error('Binding must be literal or a fixed output pointer');
  }
  return result;
}
export async function runComposition(context:CompositionContext,signal:AbortSignal):Promise<{states:Record<string,NodeState>;outputs:OutputIndex;complete:boolean;passed:boolean;unverifiedNodes:string[];blockedNodes:string[];verificationIssues:Record<string,{category:string;at:number}>}> {
  const issues=validateComposition(context.composition,context.packages);if(issues.length)throw Error(issues.join('; '));
  if(!context.sourceKey||context.sourceKey.length>256||!context.compositionKey||context.compositionKey.length>128)throw Error('SOURCE_IDENTITY_REQUIRED');
  const operationKeys=Object.fromEntries(context.composition.nodes.filter(n=>context.operationKeys&&Object.hasOwn(context.operationKeys,n.nodeKey)).map(n=>[n.nodeKey,context.operationKeys![n.nodeKey]]));
  if(Object.values(operationKeys).some(key=>typeof key!=='string'||! /^[A-Za-z0-9_.:-]{1,128}$/.test(key))||new Set(Object.values(operationKeys)).size!==Object.values(operationKeys).length)throw Error('OPERATION_MAPPING_INVALID');
  const compositionHash=createHash('sha256').update(JSON.stringify(canonical({sourceKey:context.sourceKey,compositionKey:context.compositionKey,operationKeys,composition:context.composition,packages:context.packages}))).digest('hex');
  if(typeof context.persistOutput!=='function'||typeof context.readOutput!=='function')throw Error('OUTPUT_REFERENCE_STORAGE_REQUIRED');
  const verified=new Set<string>();const verificationIssues:Record<string,{category:string;at:number}>={};
  const states=structuredClone(context.states),outputs:OutputIndex={},pending=new Set(context.composition.nodes.map(n=>n.nodeKey));
  for(const [key,old] of Object.entries(states))if(!pending.has(key)||old.compositionHash!==compositionHash)throw Error('Checkpoint composition or source identity changed');
  const save=()=>context.checkpoint(toCompositionProgress(states,compositionHash,context.compositionKey));
  while(pending.size){let advanced=false;
    for(const n of context.composition.nodes){
      if(!pending.has(n.nodeKey))continue;signal.throwIfAborted();const contract=context.packages[n.versionId].compositionContract!,old=states[n.nodeKey];
      if(old&&(old.versionId!==n.versionId||old.bundleHash!==n.bundleHash))throw Error('Checkpoint package identity changed');
      if(n.dependsOn.some(key=>!verified.has(key)))continue;
      if(old?.status==='CONFIRMED'){
        try {
          if(!old.outputRef||!context.readOutput||n.assertionKeys.some(k=>typeof old.assertionResults?.[k]!=='boolean'))throw Error('CONFIRMATION_UNAVAILABLE');
          const output=await context.readOutput(old.outputRef);signal.throwIfAborted();
          if(!matchesSchema(contract.outputSchema,output)||old.outputHash!==createHash('sha256').update(JSON.stringify(canonical(output))).digest('hex'))throw Error('CONFIRMATION_MISMATCH');
          outputs[n.nodeKey]=output;verified.add(n.nodeKey);
        }catch(error){
          if(signal.aborted)signal.throwIfAborted();if(isGlobalStop(error))throw error;
          verificationIssues[n.nodeKey]={category:'CONFIRMED_OUTPUT_UNAVAILABLE_OR_CHANGED',at:Date.now()};
        }
        pending.delete(n.nodeKey);advanced=true;continue;
      }
      if(old&&(old.sideEffect||contract.resume==='MANUAL'||contract.effects==='READ_ONLY'&&contract.resume!=='REEXECUTE_READ_ONLY')){pending.delete(n.nodeKey);continue;}
      if(old&&operationKeys[n.nodeKey]&&old.operationKey!==operationKeys[n.nodeKey])throw Error('OPERATION_MAPPING_CHANGED');
      const operationKey=old?.operationKey??operationKeys[n.nodeKey]??randomUUID();
      let failureStage='BINDINGS';let input:Record<string,unknown>;let run:Awaited<ReturnType<CompositionContext['loadFixed']>>;
      try{input=resolveBindings(n,outputs);failureStage='INPUT';if(!matchesSchema(contract.inputSchema,input))throw Error('PACKAGE_INPUT_INVALID');failureStage='LOAD';run=await context.loadFixed(n.versionId,n.bundleHash);signal.throwIfAborted();}
      catch(error){states[n.nodeKey]={status:'FAILED',operationKey,versionId:n.versionId,bundleHash:n.bundleHash,compositionHash,sideEffect:false,failureStage,errorCategory:'PRE_DISPATCH_FAILED',failedAt:Date.now(),rootType:safeRoot(error)};await save();if(signal.aborted)signal.throwIfAborted();if(isGlobalStop(error))throw error;pending.delete(n.nodeKey);advanced=true;continue;}
      states[n.nodeKey]={status:'PREPARED',operationKey,versionId:n.versionId,bundleHash:n.bundleHash,compositionHash,sideEffect:contract.effects==='BUSINESS_WRITE',dispatched:false};await save();
      let invoked=false;let globalFailure:unknown;let mustStop=false;failureStage='DISPATCH';
      try{
        signal.throwIfAborted();invoked=true;states[n.nodeKey].dispatched=true;
        const result=await run({operationKey,nodeKey:n.nodeKey,sourceKey:context.sourceKey,compositionKey:context.compositionKey,compositionHash,checkpointKeys:contract.checkpointKeys},input,signal);
        failureStage='OUTPUT';if(!matchesSchema(contract.outputSchema,result.output)||n.assertionKeys.some(k=>typeof result.assertionResults[k]!=='boolean'))throw Error('PACKAGE_ASSERTION_MISMATCH');
        failureStage='OUTPUT_STORE';if(!context.persistOutput)throw Error('OUTPUT_REFERENCE_STORAGE_REQUIRED');
        const outputRef=await context.persistOutput(n.nodeKey,result.output);if(!/^[A-Za-z0-9_.:-]{1,128}$/.test(outputRef))throw Error('OUTPUT_REFERENCE_INVALID');
        states[n.nodeKey]={...states[n.nodeKey],status:'CONFIRMED',outputRef,outputHash:createHash('sha256').update(JSON.stringify(canonical(result.output))).digest('hex'),checkpointKey:contract.checkpointKeys.at(-1),assertionResults:Object.fromEntries(n.assertionKeys.map(k=>[k,result.assertionResults[k]]))};outputs[n.nodeKey]=result.output;
      }catch(error){mustStop=isGlobalStop(error);globalFailure=error;states[n.nodeKey]={...states[n.nodeKey],failureStage,errorCategory:invoked?'PACKAGE_RESPONSE_OR_RECOVERY_UNCONFIRMED':'PRE_DISPATCH_FAILED',failedAt:Date.now(),rootType:safeRoot(error),dispatched:invoked,sideEffect:invoked&&states[n.nodeKey].sideEffect,status:invoked&&states[n.nodeKey].sideEffect?'UNKNOWN':'FAILED'};}
      await save();if(signal.aborted)signal.throwIfAborted();if(mustStop)throw globalFailure;if(states[n.nodeKey].status==='CONFIRMED')verified.add(n.nodeKey);pending.delete(n.nodeKey);advanced=true;
    }
    if(!advanced)break;
  }
  return {states,outputs,unverifiedNodes:Object.keys(verificationIssues),blockedNodes:[...pending],verificationIssues,complete:verified.size===context.composition.nodes.length,passed:context.composition.nodes.every(n=>verified.has(n.nodeKey)&&states[n.nodeKey]?.status==='CONFIRMED'&&n.assertionKeys.every(k=>states[n.nodeKey].assertionResults?.[k]===true))};
}
