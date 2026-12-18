package io.metersphere.agent.tool.functional;

import io.metersphere.agent.constants.AgentTokenScope;
import io.metersphere.agent.service.TestContextService;
import io.metersphere.agent.tool.AgentMcpToolHandler;
import io.metersphere.agent.tool.AgentMcpToolSchemas;
import org.springframework.stereotype.Component;
import java.util.*;

@Component
public class TestContextTool implements AgentMcpToolHandler {
    private final TestContextService service;
    public TestContextTool(TestContextService service) { this.service = service; }
    public String name() { return "metersphere.test.prepare"; }
    public String description() {
        return "Read a plan page with navigation candidates and up to five exact case definitions. Use focus for relation IDs on this page, known for retained revisions, detailCount=0 for summary. Never infer a pass from a shared page.";
    }
    public String requiredScope() { return AgentTokenScope.FUNCTIONAL_READ; }
    public Map<String,Object> inputSchema() {
        var id = AgentMcpToolSchemas.string(1,128);
        return AgentMcpToolSchemas.object(Map.of("projectId",id,"planId",id,"module",id,
                "priority",AgentMcpToolSchemas.stringArray(10),"focus",AgentMcpToolSchemas.stringArray(5),
                "known",AgentMcpToolSchemas.stringArray(5),
                "page",Map.of("type","integer","minimum",1,"maximum",100000),
                "pageSize",Map.of("type","integer","minimum",1,"maximum",50),
                "detailCount",Map.of("type","integer","minimum",0,"maximum",5)),List.of("projectId","planId"));
    }
    public Map<String,Object> annotations() { return AgentMcpToolSchemas.annotations(requiredScope(),true,false,true); }
    public Object execute(Map<String,Object> args) { return service.prepare(args); }
}
