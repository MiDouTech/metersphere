package io.metersphere.agent.controller;

import io.metersphere.agent.dto.AgentApiErrorDTO;
import io.metersphere.agent.service.*;
import io.metersphere.agent.service.WhiteboxAnalyzer.*;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(value={"/ai/whitebox","/api/ai/whitebox"}, produces="application/json")
public class WhiteboxController {
    private final WhiteboxService service;

    public WhiteboxController(WhiteboxService service) {
        this.service = service;
    }

    @GetMapping
    public List<WhiteboxService.Summary> history(@RequestParam String projectId,
                                                 @RequestParam(defaultValue="1") int page) {
        return ExecutionFlowDiagnostics.invoke(Map.of("projectId",projectId),"WHITEBOX_HISTORY",
            () -> service.history(projectId,page));
    }

    @GetMapping("/{id}")
    public Report detail(@RequestParam String projectId, @PathVariable String id) {
        return ExecutionFlowDiagnostics.invoke(Map.of("projectId",projectId,"requestId",id),"WHITEBOX_DETAIL",
            () -> service.detail(projectId,id));
    }

    @PostMapping
    public Report receive(@RequestBody Request request) {
        return ExecutionFlowDiagnostics.invoke(Map.of("projectId",String.valueOf(request.projectId()),
            "requestId",String.valueOf(request.requestId())),"WHITEBOX_IMPORT",() -> service.receive(request));
    }

    @io.metersphere.system.controller.handler.annotation.NoResultHolder
    @ExceptionHandler(Exception.class)
    public ResponseEntity<AgentApiErrorDTO> handle(Exception error, HttpServletRequest request) {
        return new BusinessGovernanceExceptionHandler().handle(error,request);
    }
}
