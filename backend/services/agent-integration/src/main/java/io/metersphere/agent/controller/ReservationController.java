package io.metersphere.agent.controller;

import io.metersphere.agent.dto.AgentApiErrorDTO;
import io.metersphere.agent.service.ExecutionFlowDiagnostics;
import io.metersphere.agent.service.ReservationService;
import io.metersphere.agent.service.ReservationService.*;
import io.metersphere.system.controller.handler.annotation.NoResultHolder;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(value={"/ai/reservations","/api/ai/reservations"},produces="application/json")
public class ReservationController {
    private final ReservationService service;

    public ReservationController(ReservationService service) {
        this.service=service;
    }

    @GetMapping
    public List<Item> list(@RequestParam String projectId,@RequestParam(defaultValue="1") int page) {
        return ExecutionFlowDiagnostics.invoke(Map.of("projectId",projectId),"INSTANCE_LIST",
            () -> service.list(projectId,page));
    }

    @PostMapping
    public Item apply(@RequestBody Command command) {
        return ExecutionFlowDiagnostics.invoke(Map.of("projectId",String.valueOf(command.projectId()),
            "requestId",String.valueOf(command.requestId())),"INSTANCE_RESERVATION",() -> service.apply(command));
    }

    @NoResultHolder
    @ExceptionHandler(Exception.class)
    public ResponseEntity<AgentApiErrorDTO> handle(Exception error,HttpServletRequest request) {
        return new BusinessGovernanceExceptionHandler().handle(error,request);
    }
}
