package io.metersphere.agent.controller;

import io.metersphere.agent.dto.AgentApiErrorDTO;
import io.metersphere.agent.service.ExecutionFlowDiagnostics;
import io.metersphere.agent.service.PlanRequirementService;
import io.metersphere.system.controller.handler.annotation.NoResultHolder;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(value={"/ai/quality/plans","/api/ai/quality/plans"}, produces="application/json")
public class PlanRequirementController {
    private final PlanRequirementService service;

    public PlanRequirementController(PlanRequirementService service) {
        this.service=service;
    }

    @GetMapping("/requirements")
    public PlanRequirementService.Page list(@RequestParam String projectId,@RequestParam String planId,
                                             @RequestParam(defaultValue="1") int page) {
        return ExecutionFlowDiagnostics.invoke(Map.of("projectId",projectId),"PLAN_REQUIREMENTS",
            () -> service.list(projectId,planId,page));
    }

    @NoResultHolder
    @ExceptionHandler(Exception.class)
    public ResponseEntity<AgentApiErrorDTO> handle(Exception error,HttpServletRequest request) {
        return new BusinessGovernanceExceptionHandler().handle(error,request);
    }
}
