package io.metersphere.agent.controller;

import io.metersphere.agent.dto.AgentApiErrorDTO;
import io.metersphere.agent.service.AgentBusinessAccess;
import io.metersphere.agent.service.BusinessGovernanceException;
import io.metersphere.agent.service.ExecutionFlowDiagnostics;
import io.metersphere.agent.service.QualityEvidenceWritebackService;
import io.metersphere.agent.service.QualityEvidenceWritebackService.Commit;
import io.metersphere.agent.service.QualityEvidenceWritebackService.Item;
import io.metersphere.agent.service.QualityEvidenceWritebackService.Receipt;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(value={"/ai/quality/evidence","/api/ai/quality/evidence"}, produces="application/json")
public class QualityEvidenceWritebackController {
    private final QualityEvidenceWritebackService service;

    public QualityEvidenceWritebackController(QualityEvidenceWritebackService service) {
        this.service=service;
    }

    @GetMapping("/cases")
    public List<Item> cases(@RequestParam String projectId, @RequestParam String planId,
                            @RequestParam(defaultValue="1") int page) {
        return ExecutionFlowDiagnostics.invoke(Map.of("projectId",projectId,"sessionId",planId),
                "QUALITY_EVIDENCE_CASES",()->service.cases(projectId,planId,page));
    }

    @PostMapping("/commit")
    public Receipt commit(@RequestBody Commit input) {
        return ExecutionFlowDiagnostics.invoke(Map.of("projectId",input.input()==null?"":String.valueOf(input.input().projectId()),
                "requestId",String.valueOf(input.requestId()),"sessionId",String.valueOf(input.planId())),
                "QUALITY_EVIDENCE_COMMIT",()->service.commit(input));
    }

    @GetMapping("/receipts")
    public List<Receipt> receipts(@RequestParam String projectId, @RequestParam(defaultValue="1") int page,
                                  HttpServletRequest request) {
        return ExecutionFlowDiagnostics.invoke(Map.of("projectId",projectId),"QUALITY_EVIDENCE_RECEIPTS",()->{
            String current=request.getHeader("PROJECT");
            if (current!=null && !current.equals(projectId)) throw AgentBusinessAccess.denied();
            // The web HTTP client appends _t for cache busting. Identity always comes from the session.
            if (request.getParameterMap().entrySet().stream().anyMatch(entry->
                    !List.of("projectId","page","_t").contains(entry.getKey()) || entry.getValue().length!=1))
                throw new BusinessGovernanceException("QUALITY_RECEIPT_QUERY_INVALID","仅支持按项目和页码查询本人回执");
            return service.receipts(projectId,page);
        });
    }
    @GetMapping("/receipt")
    public Receipt receipt(@RequestParam String projectId,@RequestParam String requestId) {
        return ExecutionFlowDiagnostics.invoke(Map.of("projectId",projectId,"requestId",requestId),
                "QUALITY_EVIDENCE_RECEIPT",()->service.receipt(projectId,requestId));
    }

    @io.metersphere.system.controller.handler.annotation.NoResultHolder
    @ExceptionHandler(Exception.class)
    public ResponseEntity<AgentApiErrorDTO> handle(Exception error,HttpServletRequest request) {
        return new BusinessGovernanceExceptionHandler().handle(error,request);
    }
}
