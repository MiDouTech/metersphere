package io.metersphere.agent.controller;

import io.metersphere.agent.dto.AgentApiErrorDTO;
import io.metersphere.agent.service.AgentExecutionReuseAccess;
import io.metersphere.agent.service.BusinessGovernanceException;
import io.metersphere.agent.service.ExecutionFlowDiagnostics;
import io.metersphere.agent.service.QualityEvidence;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(value={"/ai/quality/evidence", "/api/ai/quality/evidence"}, produces="application/json")
public class QualityEvidenceController {
    private final AgentExecutionReuseAccess access;

    public QualityEvidenceController(AgentExecutionReuseAccess access) {
        this.access = access;
    }

    @PostMapping
    public Object analyze(@RequestBody QualityEvidence.Input input) {
        String project = input.projectId();
        if (project == null || !project.matches("[a-zA-Z0-9_-]{1,64}"))
            throw new BusinessGovernanceException("QUALITY_INVALID","请选择有效的项目");
        return ExecutionFlowDiagnostics.invoke(Map.of("projectId", project), "QUALITY_EVIDENCE_ANALYZE", () -> {
            access.authorize(project, false, "AI_EXECUTION:READ", null);
            access.authorize(project, true, "AI_EXECUTION:RUN", null);
            return QualityEvidence.analyze(input);
        });
    }

    @io.metersphere.system.controller.handler.annotation.NoResultHolder
    @ExceptionHandler(Exception.class)
    public ResponseEntity<AgentApiErrorDTO> handle(Exception error, HttpServletRequest request) {
        return new BusinessGovernanceExceptionHandler().handle(error,request);
    }
}
