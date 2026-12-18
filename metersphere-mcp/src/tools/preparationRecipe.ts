import { z } from "zod";
import { MsApiError, type MeterSphereClient } from "../client.js";

const unsafe = /https?[:/]|www\.|msat_|\b(select|delete|insert|update|drop|alter|truncate|bearer|password|token|secret|cookie|authorization)\b|密码|密钥|口令|\d{10}|[<>@;/\\={}\p{Cc}]/iu;
const plain = z.string().trim().min(1).max(300).refine(s => !unsafe.test(s));
const id = z.string().regex(/^[A-Za-z0-9_][A-Za-z0-9_-]{0,63}$/).refine(s => !s.startsWith("msat_"));
export const recipeKey = z.string().regex(/^[\p{Script=Han}A-Za-z0-9_-]{1,32}(?:\.[\p{Script=Han}A-Za-z0-9_-]{1,32}){2}$/u)
  .refine(s => !unsafe.test(s));
const route = z.enum(["UI","DATABASE","BATCH_API"]);
export const availableRoutes = z.array(route).max(3).refine(a => new Set(a).size === a.length);
const entry = z.object({
  route, scenarioId: id.refine(s => !unsafe.test(s)).nullish(),
  conditions: plain, operation: plain, verification: plain, cleanup: plain,
  setupSeconds: z.number().int().min(0).max(86400), secondsPerRecord: z.number().int().min(0).max(86400),
  maxQuantity: z.number().int().min(1).max(100), validUntil: z.number().int().safe().positive(),
  readbackConfirmed: z.literal(true), enabled: z.boolean(),
}).strict().refine(v => !!v.scenarioId === (v.route === "BATCH_API") && v.setupSeconds + v.secondsPerRecord > 0);
const version = z.number().int().positive();
const candidate = z.object({ id, version, recipe:entry, estimatedSeconds:z.number().int().nonnegative() });
const advice = z.object({
  candidates:z.array(candidate).max(3), suggestedRoute:z.union([route,z.literal("NO_MATCH")]),
  basis:z.literal("OPERATOR_ESTIMATE"), executionAuthorized:z.literal(false),
});

export function readAdvice(raw: unknown, routes: z.infer<typeof availableRoutes>, missing:number) {
  const result=advice.parse(raw);
  const seen = new Set<string>();
  let prior = -1;
  for (const {recipe, estimatedSeconds} of result.candidates) {
    if (!routes.includes(recipe.route) || seen.has(recipe.route) || !recipe.enabled || recipe.validUntil <= Date.now() ||
        missing > recipe.maxQuantity || estimatedSeconds < prior ||
        estimatedSeconds !== recipe.setupSeconds + missing * recipe.secondsPerRecord) throw Error();
    seen.add(recipe.route);
    prior = estimatedSeconds;
  }
  if ((result.candidates[0]?.recipe.route ?? "NO_MATCH") !== result.suggestedRoute) throw Error();
  return result;
}

const record = z.object({
  projectId:id, environmentId:id, recipeKey, recipe:entry, confirm:z.literal(true),
  id:id.optional(), expectedVersion:z.number().int().nonnegative().default(0),
}).strict();
const reply = (body:object,isError=false) => ({isError,content:[{type:"text" as const,text:JSON.stringify(body)}]});

export const rememberPreparationTool = {
  name:"metersphere.functional.execution.remember_preparation",
  description:"After independent business readback and explicit approval, share a sanitized method in the organization, keyed by platform.module.purpose and environment. Store only reusable conditions, operations, verification, cleanup and estimated seconds. Never include real data, credentials, URLs, SQL or identifiers of created records. Update the exact slot with id and expectedVersion. On uncertainty inspect shared configuration metadata, never retry blindly.",
  inputSchema:record.shape,
  async handler(client:MeterSphereClient,raw:Record<string,unknown>) {
    let stage="VALIDATE";
    try {
      const args=record.parse(raw);
      const { recipe, expectedVersion, projectId, environmentId }=args;
      if (!!args.id !== (expectedVersion>0) || recipe.enabled && recipe.validUntil<=Date.now()) throw Error();
      const systemKey="MSP-PREP/"+args.recipeKey;
      const invoke=async(action:string,params:object)=>{
        const answer=await client.callNativeTool("metersphere.shared_configuration."+action,
          {sourceProjectId:projectId,...params});
        if (answer.content[0]?.type!=="text") throw Error();
        if (answer.isError) throw new MsApiError(400,answer.content[0].text);
        return JSON.parse(answer.content[0].text);
      };
      if (args.id) {
        stage="CHECK_VERSION";
        const rows=await invoke("list",{});
        if(!Array.isArray(rows) || !rows.some(row=>row.id===args.id && row.systemKey===systemKey &&
          row.environmentKey===environmentId && row.name===recipe.route && row.kind==="PLAIN" &&
          row.currentVersion===expectedVersion)) throw Error();
      }
      stage="SAVE";
      const saved=z.object({id,version}).parse(await invoke("save",{
        ...(args.id ? {id:args.id} : {}),systemKey,environmentKey:environmentId,name:recipe.route,
        kind:"PLAIN",value:JSON.stringify(recipe),expectedVersion,
      }));
      if (args.id && saved.id!==args.id) throw Error();
      return reply({...saved,route:recipe.route,source:"OPERATOR_REPORTED",executionAuthorized:false});
    } catch (error) {
      const cause=error instanceof MsApiError ? error : undefined;
      const reason=cause?.code;
      const hints:Record<string,string>={
        CONFIGURATION_KEY_UNAVAILABLE:"公共配置加密密钥不可用，请联系管理员检查部署配置。",
        CONFIGURATION_VERSION_CONFLICT:"配置已变化，请重新读取版本后核对。",
        AGENT_RESOURCE_NOT_ACCESSIBLE:"无权访问当前项目或公共配置。",
        GOVERNANCE_VALIDATION_ERROR:"请检查同名配置、脱敏内容和有效期。",
      };
      return reply({time:new Date().toISOString(),stage,code:"PREPARATION_RECIPE_"+stage,
        reason,traceId:cause?.traceId,
        message:reason && hints[reason] ? hints[reason] : stage==="SAVE"?"未确认保存结果，请核对公共配置和当前版本，禁止自动重发。":"请检查授权、适用范围、脱敏内容和版本。"},true);
    }
  },
};

const search=z.object({
  projectId:id, environmentId:id, keyword:z.string().trim().min(1).max(98).optional(),
  page:z.number().int().min(1).max(100000).default(1),
}).strict();

export const findPreparationTool = {
  name:"metersphere.functional.execution.find_preparation",
  description:"Discover organization preparation methods by business keyword and environment before asking for a recipeKey. Metadata only. Check eligibility via prepare_data using current capabilities and shortage. No credentials or operation text.",
  inputSchema:search.shape,
  async handler(client:MeterSphereClient,raw:Record<string,unknown>) {
    try {
      const args=search.parse(raw);
      const answer=await client.callNativeTool("metersphere.shared_configuration.list",{sourceProjectId:args.projectId});
      if (answer.content[0]?.type!=="text") throw Error();
      if (answer.isError) throw new MsApiError(400,answer.content[0].text);
      const rows:unknown=JSON.parse(answer.content[0].text);
      if (!Array.isArray(rows)) throw Error();
      const results=new Map<string,Set<z.infer<typeof route>>>();
      for (const row of rows) {
        if (row?.environmentKey!==args.environmentId || row.kind!=="PLAIN" ||
            typeof row.systemKey!=="string" || !row.systemKey.startsWith("MSP-PREP/")) continue;
        const key=recipeKey.safeParse(row.systemKey.slice("MSP-PREP/".length));
        const method=route.safeParse(row.name);
        if (!key.success || !method.success ||
            !key.data.toLowerCase().includes(args.keyword?.toLowerCase() ?? "")) continue;
        const methods=results.get(key.data) ?? new Set<z.infer<typeof route>>();
        methods.add(method.data);
        results.set(key.data,methods);
      }
      const start=(args.page-1)*20;
      const items=[...results.keys()].sort().slice(start,start+20).map(key=>({
        recipeKey:key, recordedRoutes:[...results.get(key)!].sort(),
      }));
      return reply({ items, hasMore:results.size>start+20, eligibilityChecked:false, executionAuthorized:false });
    } catch(error) {
      return reply({time:new Date().toISOString(),code:"PREPARATION_DISCOVERY_FAILED",
        traceId:error instanceof MsApiError ? error.traceId : undefined,message:"请核对项目、环境和公共配置读取权限。"},true);
    }
  },
};
