package io.metersphere.agent.tool.functional;

import io.metersphere.agent.constants.AgentTokenScope;
import io.metersphere.agent.service.AgentCaseManageService;
import io.metersphere.agent.tool.AgentMcpToolHandler;
import io.metersphere.agent.tool.AgentMcpToolSchemas;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
public class FunctionalCaseUpdateToolHandler implements AgentMcpToolHandler {
    @Resource
    private AgentCaseManageService agentCaseManageService;

    @Override
    public String name() {
        return "metersphere.functional.case.update";
    }

    @Override
    public String description() {
        return "Edit case definition fields only: name, moduleId, prerequisite, description, tags, steps, customFields, priority. For status only use functional.case.status.preview then update. For execution results use execution.contract, evidence.upload, execution.submit; after response loss query metersphere.operation.get with the original requestId.";
    }

    @Override
    public String requiredScope() {
        return AgentTokenScope.CASE_UPDATE;
    }

    @Override
    public Map<String, Object> inputSchema() {
        return AgentMcpToolSchemas.object(
                Map.of(
                        "projectId", AgentMcpToolSchemas.string(1, 128),
                        "caseId", AgentMcpToolSchemas.string(1, 128),
                        "expectedUpdateTime", AgentMcpToolSchemas.number(),
                        "patch", io.metersphere.agent.service.FunctionalCasePatchContract.schema(),
                        "requestId", AgentMcpToolSchemas.string(1, 128),
                        "reason", AgentMcpToolSchemas.string(1, 2000)
                ),
                List.of("projectId", "caseId", "expectedUpdateTime", "patch", "requestId")
        );
    }

    @Override
    public Map<String, Object> annotations() {
        return AgentMcpToolSchemas.annotations(requiredScope(), false, false, true);
    }

    @Override
    public Object execute(Map<String, Object> arguments) {
        return agentCaseManageService.update(arguments);
    }
}
