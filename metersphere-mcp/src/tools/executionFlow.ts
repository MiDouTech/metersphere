import { callWithExecutionHints } from '../executionHints.js';
import {z} from 'zod';
import type {MeterSphereClient} from '../client.js';
const id=z.string().min(1).max(64), key=z.string().min(1).max(128), requestId=z.string().regex(/^[A-Za-z0-9_.:-]{1,128}$/), revision=z.number().int().nonnegative();
const identity={projectId:id,sessionId:id};
const tool=(action:string,inputSchema:z.ZodRawShape)=>({name:`metersphere.execution_flow.${action}`,description:'Explicit execution-flow host integration. Preserve original scope, consume non-blocking suggestions only at natural boundaries. Current user RBAC, no new Token scope.',inputSchema,handler:(client:MeterSphereClient,args:Record<string,unknown>)=>action==='activity_append'?callWithExecutionHints(client,'metersphere.execution_flow.activity_append',args):client.callNativeTool(`metersphere.execution_flow.${action}`,args)});
export const executionFlowTools=[
 tool('plan_save',{...identity,requestId,expectedRevision:revision,seal:z.boolean().optional(),capabilities:z.record(z.unknown()).optional(),items:z.array(z.record(z.unknown())).max(1000)}),
 tool('plan_get',{...identity,cursor:revision.optional(),size:z.number().int().min(1).max(100).optional()}),
 tool('transition',{...identity,requestId,expectedRevision:revision,itemKey:key,from:key,to:key,resumeObservationRef:key.optional(),exclusionRef:key.optional(),resolvedOperations:z.array(z.record(z.unknown())).max(100).optional(),conditions:z.record(z.unknown()).optional(),suspension:z.record(z.unknown()).optional(),userRequested:z.boolean().optional(),stepResults:z.array(z.record(z.unknown())).max(100).optional()}),
 tool('activity_append',{...identity,requestId,events:z.array(z.record(z.unknown())).min(1).max(50)}),
 tool('boundary',{...identity,requestId,boundaryId:key,kind:z.enum(['CASE_END','BLOCKED','BEFORE_RESUME','BEFORE_FINISH']),itemKey:key.optional(),progressRevision:revision}),
 tool('advice_list',{...identity,cursor:revision.optional(),size:z.number().int().min(1).max(100).optional()}),
 tool('advice_respond',{...identity,requestId,expectedRevision:revision,adviceId:id,outcome:z.enum(['APPLIED','DEFERRED','DISMISSED']),reasonCategory:key.max(64),reason:z.string().min(1).max(500)}),
 tool('completion_review',{...identity,requestId:requestId.optional()}),
 tool('metrics_get',identity),
];
