package io.metersphere.agent.tool.functional;

import io.metersphere.agent.constants.AgentTokenScope;
import io.metersphere.agent.service.AgentDirectExecutionService;
import io.metersphere.agent.tool.AgentMcpToolHandler;
import io.metersphere.agent.tool.AgentMcpToolSchemas;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import java.util.*;
import java.util.function.Function;

@Configuration
public class AgentDirectExecutionTools {
    @Bean public AgentMcpToolHandler intentExecutionContract(AgentDirectExecutionService service){return handler("contract_v2",service::contractV2);}
    @Bean public AgentMcpToolHandler intentExecutionSubmit(AgentDirectExecutionService service){return handler("submit_v2",service::submitV2);}
    @Bean public AgentMcpToolHandler directExecutionContract(AgentDirectExecutionService service) {
        return handler("contract",service::contract);
    }
    @Bean public AgentMcpToolHandler directExecutionUpload(AgentDirectExecutionService service) {
        return handler("evidence.upload",service::upload);
    }
    @Bean public AgentMcpToolHandler directExecutionSubmit(AgentDirectExecutionService service) {
        return handler("submit",service::submit);
    }
    @Bean public AgentMcpToolHandler directExecutionReport(AgentDirectExecutionService service) {
        return handler("get",service::report);
    }
    private AgentMcpToolHandler handler(String action,Function<Map<String,Object>,Object> execute) {
        boolean read=Set.of("contract","contract_v2","get").contains(action);
        return new AgentMcpToolHandler() {
            public String name(){return "metersphere.functional.execution."+action;}
            public String description(){return switch(action) {
                case "contract_v2" -> "Read a frozen intent-driven contract. Equivalent paths are allowed while preserving hard conditions and every original-step coverage mapping.";
                case "submit_v2" -> "Submit current evidence, purpose and assertion-to-step mappings with PASS/FAIL/BLOCKED/NOT_EXECUTED/NOT_APPLICABLE. Preserves unverified verdicts and original case definition; requires frozen contentHash and policyHash.";
                case "contract" -> "Read case steps, contentHash and policyHash for structure-only direct execution. Agent declares SUCCESS/ERROR/BLOCKED/SKIP; actual text is not compared with expected. Cover every original position; extras and repeats are allowed and retained.";
                case "get" -> "Read an authorized direct execution report with step outcomes, evidence mapping and frozen global policy. Sensitive facts are redacted.";
                case "evidence.upload" -> "Stage a PNG/JPEG evidence file as base64 (max 5 MiB), at case scope; one image covers all steps; hashes/stepNum/purpose optional. Requires current user case execution and evidence permissions. Not visible until gate passes.";
                default -> "Validate original-step coverage and evidence structure, then publish Agent-reported results. Extra and repeated positions are retained; precedence ERROR, BLOCKED, SUCCESS, SKIP. No expected-text comparison or content reviewer. ACCEPTED/PUBLISHED means structure accepted, not independently verified execution. Requires current user case execution and evidence permissions.";
            };}
            public String requiredScope(){return read?AgentTokenScope.FUNCTIONAL_READ:AgentTokenScope.FUNCTIONAL_SUBMIT;}
            public Map<String,Object> inputSchema(){
                Map<String,Object> fields=new LinkedHashMap<>();
                fields.put("projectId",AgentMcpToolSchemas.string(1,128));fields.put("caseId",AgentMcpToolSchemas.string(1,128));
                if("get".equals(action)) fields.put("submissionId",AgentMcpToolSchemas.string(1,64));
                if("submit_v2".equals(action)){
                    fields.put("requestId",AgentMcpToolSchemas.requestId());fields.put("contentHash",AgentMcpToolSchemas.string(64,64));fields.put("policyHash",AgentMcpToolSchemas.string(64,64));
                    var intent=new LinkedHashMap<String,Object>(AgentMcpToolSchemas.object(Map.of("goal",AgentMcpToolSchemas.string(1,10000),"packageVersionId",AgentMcpToolSchemas.string(1,64),"bundleHash",AgentMcpToolSchemas.string(64,64)),List.of("goal")));
                    intent.put("additionalProperties",true);fields.put("intent",intent);
                    var evidence=Map.<String,Object>of("type","array","maxItems",10,"items",AgentMcpToolSchemas.string(1,64));
                    var assertion=AgentMcpToolSchemas.object(Map.of(
                        "assertionId",AgentMcpToolSchemas.string(1,128),
                        "originalStepNums",Map.of("type","array","minItems",1,"maxItems",100,"items",Map.of("type","integer","minimum",1,"maximum",100)),
                        "status",AgentMcpToolSchemas.enumString(List.of("PASS","FAIL","BLOCKED","NOT_EXECUTED","NOT_APPLICABLE")),
                        "actual",AgentMcpToolSchemas.string(1,20000),"reason",AgentMcpToolSchemas.string(1,2000),"evidenceIds",evidence),
                        List.of("assertionId","originalStepNums","status","actual"));
                    fields.put("assertionResults",Map.of("type","array","minItems",1,"maxItems",1000,"items",assertion));
                    var requiredEvidence=new LinkedHashMap<>(evidence);requiredEvidence.put("minItems",1);
                    fields.put("evidenceIds",requiredEvidence);fields.put("sessionId",AgentMcpToolSchemas.string(1,64));
                    return AgentMcpToolSchemas.object(fields,List.of("projectId","caseId","requestId","contentHash","policyHash","intent","assertionResults","evidenceIds"));
                }
                if(!read){fields.put("requestId",AgentMcpToolSchemas.requestId());fields.put("contentHash",AgentMcpToolSchemas.string(64,64));}
                if("evidence.upload".equals(action)) {
                    fields.put("stepNum",Map.of("type","integer","minimum",1,"maximum",1000));
                    fields.put("purpose",Map.of("type","string","enum",List.of("BEFORE_STEP","AFTER_STEP")));
                    fields.put("fileName",AgentMcpToolSchemas.string(1,200));
                    fields.put("contentType",Map.of("type","string","enum",List.of("image/png","image/jpeg")));
                    fields.put("base64",AgentMcpToolSchemas.string(1,6990508));
                }
                if("submit".equals(action)) {
                    fields.put("sessionId",AgentMcpToolSchemas.string(1,64));
                    fields.put("evidenceIds",Map.of("type","array","minItems",1,"maxItems",10,"items",AgentMcpToolSchemas.string(1,64)));
                    fields.put("policyHash",AgentMcpToolSchemas.string(64,64));
                    fields.put("steps",Map.of("type","array","minItems",1,"maxItems",1000,"items",AgentMcpToolSchemas.object(Map.of(
                            "stepNum",Map.of("type","integer","minimum",1,"maximum",1000),
                            "actual",AgentMcpToolSchemas.string(1,20000),
                            "result",Map.of("type","string","enum",List.of("SUCCESS","ERROR","BLOCKED","SKIP")),
                            "evidenceIds",Map.of("type","array","minItems",0,"maxItems",10,"items",AgentMcpToolSchemas.string(1,64))),
                            List.of("stepNum","actual","result"))));
                }
                var required=new ArrayList<>(fields.keySet());required.removeAll(List.of("contentHash","policyHash","stepNum","purpose","evidenceIds","sessionId"));
                return AgentMcpToolSchemas.object(fields,required);
            }
            public Map<String,Object> annotations(){return AgentMcpToolSchemas.annotations(requiredScope(),read,!read,!read);}
            public Object execute(Map<String,Object> args){return execute.apply(args);}
        };
    }
}
