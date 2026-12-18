package io.metersphere.agent.controller;

import io.metersphere.agent.dto.AgentApiErrorDTO;
import io.metersphere.agent.service.ExecutionFlowDiagnostics;
import io.metersphere.agent.service.MiniProgramService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping({"/ai/mini-program","/api/ai/mini-program"})
public class MiniProgramController {
    private final MiniProgramService service;

    public MiniProgramController(MiniProgramService service) { this.service=service; }

    @GetMapping("/runs")
    public List<MiniProgramService.Run> runs(@RequestParam String projectId, @RequestParam(defaultValue="1") int page) {
        return ExecutionFlowDiagnostics.invoke(Map.of("projectId",projectId),"MINI_RUNS",()->service.runs(projectId,page));
    }

    @GetMapping("/review")
    public MiniProgramService.Review review(@RequestParam String projectId,@RequestParam String executionId) {
        return ExecutionFlowDiagnostics.invoke(Map.of("projectId",projectId,"sessionId",executionId),
                "MINI_REVIEW",()->service.review(projectId,executionId));
    }

    @PostMapping("/review")
    public Map<String,Integer> change(@RequestBody MiniProgramService.Change input) {
        return ExecutionFlowDiagnostics.invoke(Map.of("projectId",String.valueOf(input.projectId()),
                "sessionId",String.valueOf(input.executionId()),"requestId",String.valueOf(input.requestId())),
                "MINI_CHANGE",()->Map.of("revision",service.change(input)));
    }

    @io.metersphere.system.controller.handler.annotation.NoResultHolder
    @ExceptionHandler(Exception.class)
    public ResponseEntity<AgentApiErrorDTO> handle(Exception error,HttpServletRequest request) {
        return new BusinessGovernanceExceptionHandler().handle(error,request);
    }
}
