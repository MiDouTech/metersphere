package io.metersphere.agent.tool.functional;

import io.metersphere.agent.constants.AgentTokenScope;
import io.metersphere.agent.service.AgentStatusService;
import io.metersphere.agent.tool.AgentMcpToolHandler;
import io.metersphere.agent.tool.AgentMcpToolSchemas;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import java.util.*;

@Configuration
public class AgentStatusTools {
    @Bean AgentMcpToolHandler statusPreview(AgentStatusService service) {
        return handler(service, "preview", "Preview status and affected plans. Use statusVersion for the same ordered targets and status.");
    }
    @Bean AgentMcpToolHandler statusUpdate(AgentStatusService service) {
        return handler(service, "update", "Adjust case status without submitting evidence. For plan-only changes supply both plan IDs.");
    }
    @Bean AgentMcpToolHandler statusBatchUpdate(AgentStatusService service) {
        return handler(service, "batch_update", "Atomically adjust up to 50 case statuses after preview.");
    }
    @Bean AgentMcpToolHandler statusHistory(AgentStatusService service) {
        return handler(service, "history", "Read manual adjustment history for a case or specific plan relation, 20 per page.");
    }

    private AgentMcpToolHandler handler(AgentStatusService service, String action, String description) {
        boolean write = action.endsWith("update");
        return new AgentMcpToolHandler() {
            public String name() { return "metersphere.functional.case.status." + action; }
            public String description() { return description; }
            public String requiredScope() { return write ? AgentTokenScope.FUNCTIONAL_SUBMIT : AgentTokenScope.FUNCTIONAL_READ; }
            public Map<String,Object> annotations() {
                return AgentMcpToolSchemas.annotations(requiredScope(), !write, false, true);
            }
            public Map<String,Object> inputSchema() {
                var id = AgentMcpToolSchemas.string(1,128);
                Map<String,Object> target = Map.of("caseId",id,"testPlanId",id,"testPlanCaseId",id);
                var fields = new LinkedHashMap<String,Object>();
                var required = new ArrayList<String>();
                fields.put("projectId", id);
                required.add("projectId");
                if (action.equals("preview") || action.equals("batch_update")) {
                    fields.put("targets", Map.of("type","array","minItems",1,"maxItems",50,
                            "items",AgentMcpToolSchemas.object(target,List.of("caseId"))));
                    required.add("targets");
                } else {
                    fields.putAll(target);
                    required.add("caseId");
                }
                if (action.equals("history")) {
                    fields.put("page",Map.of("type","integer","minimum",1,"maximum",10000));
                } else {
                    fields.put("status",AgentMcpToolSchemas.enumString(AgentStatusService.STATUSES));
                    required.add("status");
                }
                if (write) {
                    fields.put("reason",AgentMcpToolSchemas.string(1,500));
                    fields.put("confirm",Map.of("type","boolean","enum",List.of(true)));
                    fields.put("expectedStatusVersion",AgentMcpToolSchemas.string(64,64));
                    fields.put("requestId",AgentMcpToolSchemas.requestId());
                    required.addAll(List.of("reason","confirm","expectedStatusVersion","requestId"));
                }
                return AgentMcpToolSchemas.object(fields,required);
            }
            public Object execute(Map<String,Object> args) { return service.run(action,args); }
        };
    }
}
