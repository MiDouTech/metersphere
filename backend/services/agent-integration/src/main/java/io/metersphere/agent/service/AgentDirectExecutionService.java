package io.metersphere.agent.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.metersphere.agent.constants.AgentTokenScope;
import io.metersphere.agent.dto.AgentCaseDTO;
import io.metersphere.agent.dto.AgentExecutionArtifactDTO;
import io.metersphere.agent.quality.GlobalQualityGate;
import io.metersphere.agent.security.AgentFactCipher;
import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.sdk.util.JSON;
import jakarta.annotation.Resource;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.util.*;

/** Personal Agent case execution. No tasks, lease credentials or Runner dependencies. */
@Service
public class AgentDirectExecutionService {
    @Resource private JdbcTemplate jdbc;
    @Resource private AgentBusinessAccess access;
    @Resource private AgentProjectService projects;
    @Resource private AgentFunctionalCaseSearchService cases;
    @Resource private io.metersphere.functional.service.FunctionalCaseService definitions;
    @Resource private io.metersphere.agent.mapper.AgentCaseSchemaMapper schemaMapper;
    @Resource private AgentOperationExecutor operations;
    @Resource private GlobalQualityGate gate;
    @Resource private PlanRequirementService planRequirements;
    @Resource private SharedConfigurationService sharedConfigurations;
    @Resource private AgentFactCipher cipher;
    @Resource private AgentRunLifecycleService runs;
    @Resource private AgentExecutionReuseAccess reuseAccess;
    @org.springframework.beans.factory.annotation.Value("${agent.personal-execution.writes-enabled:true}")
    private boolean writesEnabled=true;
    static String aggregate(Set<String> outcomes) {
        if (outcomes.contains("ERROR")) return "ERROR";
        if (outcomes.contains("BLOCKED")) return "BLOCKED";
        return outcomes.contains("SUCCESS") ? "SUCCESS" : "SKIP";
    }

    public void assertWritesEnabled(){if(!writesEnabled)throw new MSException("PERSONAL_EXECUTION_WRITE_DISABLED");}
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_FILE = 5 * 1024 * 1024;
    static final int MAX_SUBMITTED_STEPS = 1000;
    private static final String VALIDATION_MODE = "STRUCTURE_ONLY_V1";

    private void authorize(Map<String,Object> args, boolean write) {
        access.caseProject(string(args,"caseId"),string(args,"projectId"),
                write ? "FUNCTIONAL_CASE:READ+UPDATE" : "FUNCTIONAL_CASE:READ",write,
                write ? AgentTokenScope.FUNCTIONAL_SUBMIT : AgentTokenScope.FUNCTIONAL_READ);
        if(write) access.caseProject(string(args,"caseId"),string(args,"projectId"),
                "FUNCTIONAL_CASE:READ+UPDATE",true,AgentTokenScope.CASE_ATTACHMENT);
    }

    @Transactional(readOnly=false)
    public Map<String,Object> contract(Map<String,Object> input) {
        var args=canonicalArguments(input);
        authorize(args,false);
        var source=source(args,false);
        var policy=gate.currentForSubmission();
        var response=new LinkedHashMap<String,Object>(Map.of("case",source,"contentHash",hash(source),"policyHash",policy.contentHash(),
                "policy",parse(policy.rulesJson()),"comparison","NONE_AGENT_REPORTED",
                "validationMode",VALIDATION_MODE,"resultSource","AGENT_REPORTED",
                "instructions","One case image is sufficient; contentHash, policyHash, stepNum/purpose binding are optional. Cover every original step by its 1-based position at least once. Extra and repeated steps are retained and allowed. Report observed actual and SUCCESS, ERROR, BLOCKED or SKIP; text is not compared with expected. Precedence including repeats and extras: ERROR, BLOCKED, SUCCESS, SKIP. Evidence rules still apply. No task, lease or content reviewer required; structure acceptance does not prove execution."));
        response.put("workflow", List.of(
                Map.of("tool", "metersphere.functional.execution.evidence.upload", "output", "evidenceId"),
                Map.of("tool", "metersphere.functional.execution.submit", "output", "submissionId"),
                Map.of("tool", "metersphere.functional.execution.get", "input", "submissionId")));
        response.put("recovery", Map.of("tool", "metersphere.operation.get", "reuseOriginalRequestId", true, "notFoundMeans", "UNKNOWN"));
        response.put("writesEnabled",writesEnabled);response.put("evidenceScope","CASE");response.put("minimumEvidenceCount",1);response.put("maximumEvidenceCount",10);
        response.put("stepEvidenceRequired",false);response.put("clientHashesRequired",false);
        response.put("effectiveEvidencePolicy",Map.of("ruleVersion","case-image-v1","scope","CASE",
                "minimumEvidenceCount",1,"maximumEvidenceCount",10,"stepEvidenceRequired",false,
                "requiredRoles",List.of(),"takesPrecedenceOverPolicySnapshot",true));
        response.put("definitionType",Objects.toString(source.getCaseEditType(),"UNKNOWN"));
        response.put("supported","STEP".equalsIgnoreCase(source.getCaseEditType()) && source.getSteps()!=null && !source.getSteps().isEmpty() && source.getSteps().size()<=100 && source.getSteps().stream().allMatch(step->step.getDesc()!=null && !step.getDesc().isBlank() && step.getExpected()!=null && !step.getExpected().isBlank()));
        response.put("limitations",Map.of("originalSteps",100,"submittedSteps",1000,"factsBytes",1048576));
        if(!Boolean.TRUE.equals(response.get("supported")))response.put("unsupportedReason","当前个人执行仅支持包含完整操作和预期的1至100步结构化用例");
        CaseSetupContext.instructions(response,source);
        return response;
    }

    public Map<String,Object> upload(Map<String,Object> input) {
        var args=canonicalArguments(input);
        authorize(args,true);
        var replay=operations.completed("functional.execution.evidence.upload",string(args,"requestId"),args,Map.class,()->authorize(args,true));
        if(replay.isPresent()) return evidenceState(args,replay.get());
        assertWritesEnabled();
        byte[] preparedBytes=AgentMcpTiming.measure("image_decode", () -> decodeImage(string(args,"base64"),string(args,"contentType")));
        String preparedHash=DigestUtils.sha256Hex(preparedBytes);
        var response=operations.execute("functional.execution.evidence.upload",string(args,"requestId"),args,Map.class,
                () -> authorize(args,true), () -> {
                    assertWritesEnabled();
                    var source=AgentMcpTiming.measure("source_read", () -> source(args));
                    if(MAPPER.valueToTree(definition(source)).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>1048576)fail("STEP_FACTS_LIMIT_EXCEEDED");
                    String name=string(args,"fileName"), type=string(args,"contentType");
                    if(name.length()>200 || name.contains("/") || name.contains("\\") || name.chars().anyMatch(c->c<32 || c=='"')) fail("QUALITY_CASE_EVIDENCE_INVALID");
                    byte[] bytes=preparedBytes;
                    String suffix="image/png".equals(type)?".png":".jpg";
                    if(!(name.toLowerCase(Locale.ROOT).endsWith(suffix) || "image/jpeg".equals(type) && name.toLowerCase(Locale.ROOT).endsWith(".jpeg"))) fail("QUALITY_CASE_EVIDENCE_INVALID");
                    var token=AgentTokenContext.get();
                    // Serialize a token's pending upload quota, including concurrent requests.
                    AgentMcpTiming.measure("upload_quota_lock", () -> jdbc.queryForList("SELECT id FROM agent_token WHERE id=? FOR UPDATE",token.getId()));
                    var quota=AgentMcpTiming.measure("upload_quota_sum", () -> jdbc.queryForMap("SELECT COALESCE(SUM(CASE WHEN expires_at>? THEN size_bytes ELSE 0 END),0) AS active_bytes, COALESCE(SUM(size_bytes),0) AS physical_bytes FROM agent_case_evidence WHERE token_id=? AND submission_id IS NULL",System.currentTimeMillis(),token.getId()));
                    if(((Number)quota.get("active_bytes")).longValue()+bytes.length>50L*1024*1024
                            || ((Number)quota.get("physical_bytes")).longValue()+bytes.length>100L*1024*1024) fail("STEP_FACTS_LIMIT_EXCEEDED");
                    String id=UUID.randomUUID().toString(); long now=System.currentTimeMillis();
                    jdbc.update("INSERT INTO agent_case_evidence(id,token_id,user_id,project_id,case_id,content_hash,step_num,purpose,file_name,content_type,size_bytes,sha256,payload,create_time,expires_at,evidence_scope,definition_hash_version,definition_snapshot) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                            id,token.getId(),token.getUserId(),args.get("projectId"),args.get("caseId"),hash(source),null,null,name,type,bytes.length,preparedHash,bytes,now,now+86400000L,"CASE","definition-v2",cipher.protect(MAPPER.valueToTree(definition(source)).toString()));
                    return Map.of("evidenceId",id,"sha256",preparedHash,"sizeBytes",bytes.length,"expiresAt",now+86400000L,"evidenceScope","CASE","caseId",args.get("caseId"),"projectId",args.get("projectId"));
                });
        return evidenceState(args,response);
    }

    public Map<String,Object> evidenceState(Map<String,Object> input,Map<String,Object> response) {
        var args=canonicalArguments(input);
        authorize(args,true);
        var result=new LinkedHashMap<String,Object>(response);
        var files=jdbc.queryForList("SELECT submission_id,expires_at FROM agent_case_evidence WHERE id=? AND token_id=? AND case_id=? AND project_id=?",response.get("evidenceId"),AgentTokenContext.get().getId(),args.get("caseId"),args.get("projectId"));
        result.put("resourceState",files.isEmpty()?"EXPIRED":files.getFirst().get("submission_id")!=null?"CONSUMED":((Number)files.getFirst().get("expires_at")).longValue()<=System.currentTimeMillis()?"EXPIRED":"STAGED");
        return result;
    }

    public Map<String,Object> report(Map<String,Object> input) {
        var args=canonicalArguments(input);
        authorize(args,false);
        return authorizedReport(args);
    }

    /** Internal publication reader supporting authenticated browser Session and Agent Token alike. */
    public Map<String,Object> reportForPackage(Map<String,Object> args) {
        String project=string(args,"projectId"),caseId=string(args,"caseId");
        reuseAccess.authorize(project,false,"FUNCTIONAL_CASE:READ",AgentTokenScope.FUNCTIONAL_READ);
        Long count=jdbc.queryForObject("SELECT COUNT(*) FROM functional_case WHERE id=? AND project_id=? AND deleted=0",Long.class,caseId,project);
        if(count==null || count!=1)throw AgentBusinessAccess.denied();
        return authorizedReport(args);
    }

    private Map<String,Object> authorizedReport(Map<String,Object> args) {
        var rows=jdbc.queryForList("SELECT id,result,gate_status,review_code,reviewer_version,content_hash,policy_hash,facts,create_time FROM agent_case_submission WHERE id=? AND case_id=? AND project_id=?",
                string(args,"submissionId"),string(args,"caseId"),string(args,"projectId"));
        if(rows.size()!=1) throw AgentBusinessAccess.denied();
        var result=new LinkedHashMap<String,Object>();
        // Normalize driver column labels before dropping JdbcTemplate's case-insensitive map.
        for(String column:List.of("id","result","gate_status","review_code","reviewer_version","content_hash","policy_hash","facts","create_time"))result.put(column,rows.getFirst().get(column));
        result.put("facts",parse(io.metersphere.agent.security.AgentSensitiveDataSanitizer.sanitizeJson(cipher.reveal((String)result.get("facts")))));
        // Keep legacy fields readable while exposing the same status vocabulary as submit.
        String gateStatus = (String) result.get("gate_status");
        result.put("submissionId", result.get("id"));
        result.put("caseId", args.get("caseId"));
        result.put("gateStatus", gateStatus);
        result.put("publishStatus", "ACCEPTED".equals(gateStatus) ? "PUBLISHED" : "NEEDS_REVIEW".equals(gateStatus) ? "NOT_PUBLISHED" : "UNKNOWN");
        result.put("policyHash", result.get("policy_hash"));
        result.put("contentHash", result.get("content_hash"));
        result.put("reviewerVersion", result.get("reviewer_version"));
        JsonNode facts = (JsonNode)result.get("facts");
        result.put("validationMode", facts.path("validationMode").asText("LEGACY"));
        result.put("resultSource", facts.path("resultSource").asText("LEGACY"));
        result.put("evidenceScope",facts.path("evidenceScope").asText("STEP"));
        result.put("evidenceIds",facts.path("evidenceIds"));
        result.put("issues", "NEEDS_REVIEW".equals(gateStatus)
                ? List.of(Map.of("ruleId", "Q-EVIDENCE-CONTENT", "code", Objects.toString(result.get("review_code"), "EVIDENCE_REVIEW_UNAVAILABLE"),
                    "message", "证据内容尚未通过独立核验；正式附件和执行结果未更新"))
                : List.of());
        return result;
    }

    public Map<String,Object> submit(Map<String,Object> input) {
        return submitInternal(input,false);
    }

    static Map<String,Object> dataPreparation(boolean supported, PlanRequirementService.Page demand) {
        String next;
        if (!supported) next="CLARIFY_CASE";
        else if (demand==null) next="READ_PREREQUISITE";
        else if (demand.hasMore()) next="CHECK_REMAINING_REQUIREMENTS";
        else if (demand.items().stream().anyMatch(row -> !"REUSABLE".equals(row.status()) && !"UNDECLARED".equals(row.status())))
            next="REVIEW_DATA_BINDING";
        else if (demand.items().isEmpty() || demand.items().stream().anyMatch(row -> "UNDECLARED".equals(row.status())))
            next="READ_PREREQUISITE";
        else next="CHECK_LIVE_STOCK";
        return Map.of(
            "next",next, "dataVerified",false, "requiresTask",false,
            "beforeCreate",List.of("Check the target test environment, tenant, user permissions and required state.",
                "Count only distinct eligible records reserved for this run. Create only the shortfall. Unknown stock is not zero."),
            "routes",Map.of(
                "AI_UI_DB","Use authorized browser actions or an approved business database operation. Preview affected rows and confirm writes. Never use MSP storage as the business database.",
                "BATCH_API","Use a matching approved scenario for repeated records. Confirm environment and count, use one stable request ID and reconcile partial or unknown results before any other action."),
            "afterCreate","Read back unique IDs, state, ownership and quantity. Retain redacted evidence and cleanup instructions. Stop if tools, permission or verification are missing.");
    }

    static Map<String,Object> checkStock(Map<String,Object> guide, PlanRequirementService.Page demand, Object value) {
        if (!(value instanceof Map<?,?> raw) || !Set.of("environmentId","required","reserved","recipeKey","availableRoutes").containsAll(raw.keySet()))
            throw new MSException("AGENT_VALIDATION_ERROR");
        Map<String,Object> check=new HashMap<>();
        raw.forEach((k,v)->check.put(k.toString(),v));
        String environment=string(check,"environmentId");
        if (!environment.matches("[A-Za-z0-9_][A-Za-z0-9_-]{0,63}") || environment.startsWith("msat_"))
            fail("AGENT_VALIDATION_ERROR");
        Integer required=check.containsKey("required") ? number(check,"required") : null;
        Integer reserved=check.containsKey("reserved") ? number(check,"reserved") : null;
        if ((required!=null && (required<1 || required>100000)) || (reserved!=null && (reserved<0 || reserved>100000)))
            fail("AGENT_VALIDATION_ERROR");
        var result=new LinkedHashMap<>(guide);
        result.put("environmentId",environment);
        result.put("stockSource","AGENT_REPORTED");
        if (!Set.of("READ_PREREQUISITE","CHECK_LIVE_STOCK").contains(guide.get("next"))) return result;
        if (demand!=null && demand.items().size()>1) {
            result.put("next","REVIEW_EACH_REQUIREMENT");
            return result;
        }
        if ("CHECK_LIVE_STOCK".equals(guide.get("next"))) {
            var bound=demand.items().getFirst().quantity();
            if (bound==null || bound<1 || (required!=null && !required.equals(bound))) {
                result.put("next","REVIEW_DATA_BINDING");
                return result;
            }
            required=bound;
        }
        if (required==null) return result;
        result.put("required",required);
        result.put("next","CHECK_LIVE_STOCK");
        if (reserved!=null) {
            int missing=Math.max(0,required-reserved);
            result.put("reserved",reserved);
            result.put("missing",missing);
            result.put("next",missing==0?"VERIFY_RESERVED_DATA":"PREPARE_SHORTFALL");
        }
        return result;
    }

    @Transactional
    public Map<String,Object> contractV2(Map<String,Object> input){
        var result=new LinkedHashMap<String,Object>(contract(input));
        PlanRequirementService.Page demand=null;
        if(input.containsKey("planId")) {
            var source=(AgentCaseDTO)result.get("case");
            String plan=string(input,"planId");
            demand=planRequirements.forCase(source.getProjectId(),plan,source.getCaseId());
            result.put("preparation",Map.of("planId",plan,"requirements",demand.items(),
                "hasMore",demand.hasMore(),"dataVerified",false));
        }
        String hash=(String)result.get("contentHash");
        var intent=DirectCaseIntent.describe((AgentCaseDTO)result.get("case"),hash,Boolean.TRUE.equals(result.get("supported")));
        result.put("intentGuide",intent);
        if (input.containsKey("stepCheck")) {
            if (!(input.get("stepCheck") instanceof Map<?,?> check)) fail("AGENT_VALIDATION_ERROR");
            result.put("stepReview",Map.of("next",DirectCaseIntent.check((Map<?,?>)input.get("stepCheck"),
                intent,hash,(String)result.get("policyHash")),"outcomeVerified",false));
        }
        var guide=dataPreparation(!"CLARIFY_CASE".equals(intent.get("next")),demand);
        var stock=input.containsKey("dataCheck")?checkStock(guide,demand,input.get("dataCheck")):guide;
        if (input.get("dataCheck") instanceof Map<?,?> check &&
            (check.containsKey("recipeKey") || check.containsKey("availableRoutes"))) {
            if (!(check.get("recipeKey") instanceof String key) || !(check.get("availableRoutes") instanceof List<?> routes))
                throw PreparationRecipe.invalid();
            if ("PREPARE_SHORTFALL".equals(stock.get("next"))) {
                String project=((AgentCaseDTO)result.get("case")).getProjectId();
                stock.put("reuse",sharedConfigurations.preparationRoutes(project,key,(String)stock.get("environmentId"),
                    routes,(int)stock.get("missing")));
            }
        }
        result.put("dataPreparation",stock);
        result.put("workflow",List.of(
            Map.of("tool","metersphere.functional.execution.evidence.upload","output","evidenceId"),
            Map.of("tool","metersphere.functional.execution.submit_v2","output","submissionId"),
            Map.of("tool","metersphere.functional.execution.get","input","submissionId")));
        result.put("clientHashesRequired",true);
        result.put("validationMode","INTENT_COVERAGE_V2");
        result.put("assertionStatuses",List.of("PASS","FAIL","BLOCKED","NOT_EXECUTED","NOT_APPLICABLE"));
        result.put("instructions","Freeze contentHash and policyHash. Preserve purpose and hard conditions; equivalent paths are allowed. Map each assertion to originalStepNums and provide current evidence. Unverified assertions cannot pass. Verify prerequisites and live data first. Missing declarations do not mean no data is needed. Review all requirements when hasMore is true.");
        CaseSetupContext.instructions(result,(AgentCaseDTO)result.get("case"));
        return result;
    }

    public Map<String,Object> submitV2(Map<String,Object> input){return submitInternal(input,true);}

    @SuppressWarnings("unchecked")
    private Map<String,Object> submitInternal(Map<String,Object> input,boolean intentMode) {
        var args=canonicalArguments(input);
        authorize(args,true);
        String operation=intentMode?"functional.execution.submit_v2":"functional.execution.submit";
        var replay=operations.completed(operation,string(args,"requestId"),args,Map.class,()->authorize(args,true));
        if(replay.isPresent()) return replay.get();
        return operations.execute(operation,string(args,"requestId"),args,Map.class,
                () -> authorize(args,true), () -> {
                    assertWritesEnabled();
                    // Same case row as normal editing; no stale source may be published.
                    jdbc.queryForList("SELECT id FROM functional_case WHERE id=? FOR UPDATE",args.get("caseId"));
                    var source=AgentMcpTiming.measure("source_read", () -> source(args));
                    String sourceHash=hash(source);

                    List<Map<String,Object>> assertionResults=null;
                    if(intentMode){
                        if(!sourceHash.equals(args.get("contentHash")) || !gate.currentForSubmission().contentHash().equals(args.get("policyHash")))fail("VERSION_CONFLICT");
                        if(!(args.get("assertionResults") instanceof List<?>))fail("QUALITY_FINAL_FACTS_INCOMPLETE");
                        assertionResults=(List<Map<String,Object>>)args.get("assertionResults");
                        DirectCaseIntent.validateReferences(source,sourceHash,assertionResults);
                        if(!(args.get("intent") instanceof Map<?,?> intent) || !(intent.get("goal") instanceof String goal) || goal.isBlank())fail("QUALITY_ASSERTION_INVALID");
                    }
                    JsonNode steps=MAPPER.valueToTree(intentMode?AgentExecutionReuseContract.mappedSteps(assertionResults,source.getSteps().size()):args.get("steps"));
                    requireStepCoverage(steps,source.getSteps().size());
                    var token=AgentTokenContext.get(); long now=System.currentTimeMillis();
                    Set<String> evidenceIds=collectEvidence(args,steps);
                    List<Map<String,Object>> evidence=new ArrayList<>(); Set<String> outcomes=new HashSet<>();
                    long totalBytes=0;
                    var orderedIds=new ArrayList<>(new TreeSet<>(evidenceIds));
                    var parameters=new ArrayList<Object>(orderedIds);
                    parameters.addAll(List.of(token.getId(),token.getUserId(),args.get("projectId"),args.get("caseId"),now));
                    var evidenceRows=AgentMcpTiming.measure("evidence_lock_read", () -> jdbc.queryForList("SELECT id,file_name,content_type,size_bytes,sha256,evidence_scope,definition_hash_version,content_hash FROM agent_case_evidence WHERE id IN ("+String.join(",",Collections.nCopies(orderedIds.size(),"?"))+") AND token_id=? AND user_id=? AND project_id=? AND case_id=? AND submission_id IS NULL AND expires_at>? ORDER BY id FOR UPDATE",parameters.toArray()));
                    if(evidenceRows.size()!=orderedIds.size()) fail("QUALITY_CASE_EVIDENCE_INVALID");
                    for(var file:evidenceRows) {
                        String algorithm=Objects.toString(file.get("definition_hash_version"),"legacy-dto-v1");
                        if("definition-v2".equals(algorithm)) {
                            if(!sourceHash.equals(file.get("content_hash"))) fail("VERSION_CONFLICT");
                        } else if("legacy-dto-v1".equals(algorithm)) {
                            var legacy=cases.getById(string(args,"caseId"),true,null);
                            legacy.getSteps().forEach(step->{step.setActualResult(null);step.setExecuteResult(null);});
                            legacy.setLastExecuteResult(null);legacy.setLastExecuteUser(null);legacy.setLastExecuteUserName(null);
                            if(!operations.hash(MAPPER.convertValue(legacy,Map.class)).equals(file.get("content_hash"))) fail("VERSION_CONFLICT");
                        } else fail("VERSION_CONFLICT");
                        totalBytes+=((Number)file.get("size_bytes")).longValue();
                        if(totalBytes>50L*1024*1024) fail("STEP_FACTS_LIMIT_EXCEEDED");
                        evidence.add(file);
                    }
                    for(JsonNode step:steps) {
                        if(!step.path("actual").isTextual() || step.path("actual").asText().isBlank() || step.path("actual").asText().length()>20000) fail("QUALITY_ASSERTION_INVALID");
                        if(!step.path("result").isTextual() || !(intentMode?Set.of("SUCCESS","ERROR","BLOCKED","PENDING","SKIP"):Set.of("SUCCESS","ERROR","BLOCKED","SKIP")).contains(step.path("result").asText())) fail("QUALITY_ASSERTION_INVALID");
                        outcomes.add(step.path("result").asText());
                    }
                    var policy=gate.currentForSubmission();
                    List<AgentExecutionArtifactDTO> artifacts=new ArrayList<>();
                    for(var file:evidence) {
                        var artifact=new AgentExecutionArtifactDTO(); artifact.setContentType((String)file.get("content_type"));
                        artifact.setSizeBytes(((Number)file.get("size_bytes")).longValue()); artifacts.add(artifact);
                    }
                    gate.verifyDirectCaseEvidence(artifacts);
                    String id=UUID.randomUUID().toString(), result=intentMode?AgentExecutionReuseContract.caseResult(assertionResults.stream().map(a->AgentExecutionReuseContract.text(a,"status")).toList()):aggregate(outcomes);
                    var facts=new LinkedHashMap<String,Object>();
                    facts.put("schemaVersion","direct-execution.v2");facts.put("definition",definition(source));facts.put("steps",steps);
                    if(intentMode){facts.put("assertionResults",assertionResults);facts.put("intent",args.get("intent"));facts.put("schemaVersion","intent-execution.v1");}
                    facts.put("policySnapshot",parse(policy.rulesJson()));facts.put("evidence",evidence);facts.put("evidenceIds",evidenceIds);
                    facts.put("evidenceScope","CASE");facts.put("validationMode",VALIDATION_MODE);facts.put("resultSource","AGENT_REPORTED");
                    facts.put("directEvidenceRuleVersion","case-image-v1");
                    if(intentMode)facts.put("validationMode","INTENT_COVERAGE_V2");
                    String encodedFacts=JSON.toJSONString(facts);
                    if(encodedFacts.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>1024*1024)
                        fail("STEP_FACTS_LIMIT_EXCEEDED");
                    jdbc.update("INSERT INTO agent_case_submission(id,token_id,user_id,project_id,case_id,content_hash,policy_hash,facts,result,create_time,gate_status,review_code,reviewer_version,definition_hash_version,facts_schema_version) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                            id,token.getId(),token.getUserId(),args.get("projectId"),args.get("caseId"),sourceHash,policy.contentHash(),cipher.protect(encodedFacts),result,now,"ACCEPTED","STRUCTURE_VALIDATED","structure-v1","definition-v2","direct-execution.v2");
                    jdbc.batchUpdate("INSERT INTO agent_case_submission_evidence(submission_id,evidence_id,retain_until) VALUES (?,?,?)",
                            orderedIds.stream().map(evidenceId -> new Object[]{id,evidenceId,now+30L*86400000}).toList());
                    var publishedAttachments=new ArrayList<Map<String,Object>>();
                    var attachmentRows=new ArrayList<Object[]>();
                    var consumedRows=new ArrayList<Object[]>();
                    for(var file:evidence) {
                        String association=UUID.randomUUID().toString();
                        publishedAttachments.add(Map.of("evidenceId",file.get("id"),"fileId",file.get("id"),"associationId",association,"fileName",file.get("file_name"),"contentType",file.get("content_type"),"sizeBytes",file.get("size_bytes"),"sha256",file.get("sha256"),"submissionId",id));
                        consumedRows.add(new Object[]{id,file.get("id")});
                        attachmentRows.add(new Object[]{association,args.get("caseId"),file.get("id"),file.get("file_name"),file.get("size_bytes"),token.getUserId(),now});
                    }
                    jdbc.batchUpdate("UPDATE agent_case_evidence SET submission_id=? WHERE id=?",consumedRows);
                    jdbc.batchUpdate("INSERT INTO functional_case_attachment(id,case_id,file_id,file_name,size,local,create_user,create_time,file_source) VALUES (?,?,?,?,?,1,?,?, 'ATTACHMENT')",attachmentRows);
                    AgentMcpTiming.measure("publish_case_and_plans", () -> {
                        definitions.publishPersonalExecution(string(args,"projectId"),string(args,"caseId"),id,result,token.getUserId(),now);
                        return null;
                    });
                    if(args.get("sessionId") instanceof String session)runs.link(string(args,"projectId"),session,"submission:"+id,Map.of("submissionId",id));
                    var response=new LinkedHashMap<String,Object>(Map.of("submissionId",id,"caseId",args.get("caseId"),"result",result,"gateStatus","ACCEPTED","publishStatus","PUBLISHED","attachmentIds",evidenceIds,"policyHash",policy.contentHash(),"validationMode",VALIDATION_MODE,"resultSource","AGENT_REPORTED"));
                    response.put("evidenceIds",evidenceIds);response.put("evidenceScope","CASE");response.put("attachments",publishedAttachments);if(intentMode)response.put("validationMode","INTENT_COVERAGE_V2");return response;
                });
    }

    static void requireStepCoverage(JsonNode steps, int requiredCount) {
        if(steps==null || !steps.isArray() || steps.isEmpty() || steps.size()>MAX_SUBMITTED_STEPS)
            fail("QUALITY_FINAL_FACTS_INCOMPLETE");
        Set<Integer> covered=new HashSet<>();
        for(JsonNode step:steps) {
            JsonNode number=step.path("stepNum");
            if(!step.isObject() || !number.isIntegralNumber() || !number.canConvertToInt()
                    || number.intValue()<1 || number.intValue()>MAX_SUBMITTED_STEPS)
                fail("QUALITY_FINAL_FACTS_INCOMPLETE");
            if(number.intValue()<=requiredCount) covered.add(number.intValue());
        }
        if(covered.size()!=requiredCount) fail("QUALITY_FINAL_FACTS_INCOMPLETE");
    }

    Map<String,Object> canonicalArguments(Map<String,Object> input) {
        var args=new LinkedHashMap<>(input);
        args.put("projectId",projects.resolveProjectId(string(input,"projectId")));
        return args;
    }

    private AgentCaseDTO source(Map<String,Object> args) {return source(args,true);}
    private AgentCaseDTO source(Map<String,Object> args,boolean executable) {
        String project=string(args,"projectId"),id=string(args,"caseId");
        var detail=definitions.getAgentCaseDetails(List.of(id),project,true).get(id);
        if(detail==null || !project.equals(detail.getProjectId())) throw AgentBusinessAccess.denied();
        var source=new AgentCaseDTO();
        source.setCaseId(id);source.setProjectId(project);source.setName(detail.getName());source.setVersionId(detail.getVersionId());
        schemaMapper.enrichDetail(source,detail,new ArrayList<>());
        source.setExecutionRef(null);source.setExecutionFacts(null);source.setLastExecuteResult(null);
        source.setLastExecuteUser(null);source.setLastExecuteUserName(null);source.setUpdateTime(null);
        source.setReviewStatus(null);source.setModuleId(null);source.setModulePath(null);
        if(source.getCustomFields()!=null)source.setCustomFields(source.getCustomFields().stream().filter(field->!Boolean.TRUE.equals(field.getInternal())).sorted(java.util.Comparator.comparing(io.metersphere.system.dto.sdk.TemplateCustomFieldDTO::getFieldId)).map(field->{
            var value=new io.metersphere.system.dto.sdk.TemplateCustomFieldDTO();value.setFieldId(field.getFieldId());value.setDefaultValue(field.getDefaultValue());return value;
        }).toList());
        if(source.getSteps()!=null)source.getSteps().forEach(step->{step.setActualResult(null);step.setExecuteResult(null);});
        CaseSetupContext.attach(source,definitions,schemaMapper);
        if(!executable)return source;
        if(!"STEP".equalsIgnoreCase(source.getCaseEditType())) fail("CASE_CONTENT_MISSING");
        if(source.getSteps()==null || source.getSteps().isEmpty() || source.getSteps().size()>100) fail("CASE_CONTENT_MISSING");
        for(var step:source.getSteps()) {
            if(step.getDesc()==null || step.getDesc().isBlank() || step.getExpected()==null || step.getExpected().isBlank()) fail("CASE_CONTENT_MISSING");
            step.setActualResult(null);step.setExecuteResult(null);
        }
        return source;
    }
    static Set<String> collectEvidence(Map<String,Object> args,JsonNode steps) {
        Set<String> ids=new LinkedHashSet<>();
        if(args.containsKey("evidenceIds")) collectIds(MAPPER.valueToTree(args.get("evidenceIds")),ids);
        for(JsonNode step:steps) if(step.has("evidenceIds")) collectIds(step.get("evidenceIds"),ids);
        if(ids.isEmpty()) fail("QUALITY_CASE_EVIDENCE_REQUIRED");
        if(ids.size()>1000) fail("STEP_FACTS_LIMIT_EXCEEDED");
        return ids;
    }
    private static void collectIds(JsonNode values,Set<String> ids) {
        if(!values.isArray() || values.size()>10) fail("QUALITY_CASE_EVIDENCE_INVALID");
        for(JsonNode value:values) {
            if(!value.isTextual() || value.asText().isBlank() || value.asText().length()>64) fail("QUALITY_CASE_EVIDENCE_INVALID");
            ids.add(value.asText());
        }
    }
    private String hash(AgentCaseDTO source) {return operations.hash(definition(source));}
    /** Versioned whitelist: additions to query DTOs cannot change a definition-v2 fingerprint. */
    static Map<String,Object> definition(AgentCaseDTO source) {
        var result=new LinkedHashMap<String,Object>();
        result.put("caseId",source.getCaseId());result.put("projectId",source.getProjectId());
        result.put("versionId",source.getVersionId());result.put("name",source.getName());
        result.put("caseEditType",source.getCaseEditType());result.put("description",source.getDescription());
        if (source.getSetupCases()!=null && !source.getSetupCases().isEmpty())
            result.put("setupCases",source.getSetupCases());
        result.put("prerequisite",source.getPrerequisite());result.put("priority",source.getPriority());
        var fields=new ArrayList<Map<String,Object>>();
        if(source.getCustomFields()!=null)for(var field:source.getCustomFields()) {
            var value=new LinkedHashMap<String,Object>();value.put("fieldId",field.getFieldId());value.put("value",field.getDefaultValue());fields.add(value);
        }
        result.put("customFields",fields);
        var steps=new ArrayList<Map<String,Object>>();
        if(source.getSteps()!=null)for(int i=0;i<source.getSteps().size();i++) {
            var step=source.getSteps().get(i);var value=new LinkedHashMap<String,Object>();
            value.put("position",i+1);value.put("description",step.getDesc());value.put("expected",step.getExpected());steps.add(value);
        }
        result.put("steps",steps);return result;
    }
    static byte[] decodeImage(String base64,String type) {
        if(base64.length()>((MAX_FILE+2)/3)*4 || !Set.of("image/png","image/jpeg").contains(type)) throw new MSException("QUALITY_CASE_EVIDENCE_INVALID");
        try {
            byte[] bytes=Base64.getDecoder().decode(base64);
            if(bytes.length==0 || bytes.length>MAX_FILE) throw new IllegalArgumentException();
            try(var input=ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
                var readers=ImageIO.getImageReaders(input);
                if(!readers.hasNext()) throw new IllegalArgumentException();
                var reader=readers.next();
                try {
                    reader.setInput(input);
                    String format=reader.getFormatName();
                    if(!("image/png".equals(type)?"png":"JPEG").equalsIgnoreCase(format)
                            || (long)reader.getWidth(0)*reader.getHeight(0)>20_000_000L) throw new IllegalArgumentException();
                    if(reader.getWidth(0)<64 || reader.getHeight(0)<64 || reader.read(0)==null) throw new IllegalArgumentException();
                } finally {reader.dispose();}
            }
            return bytes;
        } catch(Exception error) { throw new MSException("QUALITY_CASE_EVIDENCE_INVALID"); }
    }
    @Scheduled(fixedDelay=3600000)
    public void expirePendingEvidence() {
        long now=System.currentTimeMillis();
        jdbc.update("DELETE FROM agent_case_evidence WHERE submission_id IS NULL AND expires_at<? AND NOT EXISTS (SELECT 1 FROM agent_case_submission_evidence r WHERE r.evidence_id=agent_case_evidence.id AND r.retain_until>?) AND NOT EXISTS (SELECT 1 FROM historical_evidence_retention h WHERE h.kind='PERSONAL' AND h.evidence_id=agent_case_evidence.id) LIMIT 1000",now,now);
    }
    private static String string(Map<String,Object> args,String key) {
        if(!(args.get(key) instanceof String value) || value.isBlank()) throw new MSException("AGENT_VALIDATION_ERROR");
        return (String)args.get(key);
    }
    private static int number(Map<String,Object> args,String key) {
        if(!(args.get(key) instanceof Number value) || value.doubleValue()!=value.intValue()) throw new MSException("AGENT_VALIDATION_ERROR");
        return ((Number)args.get(key)).intValue();
    }
    private static JsonNode parse(String json) {
        try{return MAPPER.readTree(json);}catch(Exception error){throw new MSException("QUALITY_CONTRACT_INVALID");}
    }
    private static void fail(String code) {throw new MSException(code);}
}
