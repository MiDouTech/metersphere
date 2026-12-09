package io.metersphere.agent.tool;

import io.metersphere.agent.service.AgentRunLifecycleService;
import java.util.*;
import org.springframework.context.annotation.*;

@Configuration
public class AgentRunLifecycleTools {
  @Bean
  public AgentMcpToolHandler executorRunManage(AgentRunLifecycleService service) {
    return new AgentMcpToolHandler() {
      public String name() {
        return "metersphere.executor.run";
      }

      public String requiredScope() {
        return "USER_RBAC";
      }

      public String description() {
        return "Accept a testing assignment with START before preparation; UPDATE freezes scope and"
                   + " reports phases. START accepts optional previousSessionId for a new retest."
                   + " UPDATE materials are objects with id and version or hash (optional title)."
                   + " KNOWLEDGE CANDIDATE needs difference,basis,environment and"
                   + " baseline={assetId,versionId} or baseline={newKnowledge:true}; FAILED retains"
                   + " candidate context with safe reason. UPDATE/FINISH/KNOWLEDGE require"
                   + " data.expectedRevision from GET. FINISH validates every checkpoint and"
                   + " retention. GET recovers the same session and outcome after a lost response."
                   + " No knowledge asset required. Use stable requestId; never invent results or"
                   + " infer finish from heartbeat expiry. FINISH queues assessment. HEARTBEAT"
                   + " every 30 seconds. CHECKPOINT and RECOVER require expectedRevision; resolve"
                   + " unknown operation receipts before recovery. KNOWLEDGE_JOBS pages authorized"
                   + " work; KNOWLEDGE_CLAIM requestId is leaseId, renew using KNOWLEDGE_HEARTBEAT"
                   + " and send leaseId to KNOWLEDGE. assessmentVersion=2 NO_CHANGE requires basis"
                   + " and assessedScope.";
      }

      public Map<String, Object> annotations() {
        return AgentMcpToolSchemas.annotations("USER_RBAC", false, false, true);
      }

      public Map<String, Object> inputSchema() {
        var fields = new LinkedHashMap<String, Object>();
        fields.put(
            "action",
            AgentMcpToolSchemas.enumString(
                List.of(
                    "START",
                    "GET",
                    "LIST",
                    "SOURCE",
                    "RECEIPT",
                    "UPDATE",
                    "FINISH",
                    "LINK_SUBMISSION",
                    "KNOWLEDGE",
                    "HEARTBEAT",
                    "CHECKPOINT",
                    "RECOVER",
                    "KNOWLEDGE_JOBS",
                    "KNOWLEDGE_CLAIM",
                    "KNOWLEDGE_HEARTBEAT",
                    "KNOWLEDGE_RETRY")));
        fields.put("projectId", AgentMcpToolSchemas.string(1, 64));
        fields.put("sessionId", AgentMcpToolSchemas.string(1, 64));
        fields.put("previousSessionId", AgentMcpToolSchemas.string(1, 64));
        fields.put("executorId", AgentMcpToolSchemas.string(1, 64));
        fields.put("requestId", AgentMcpToolSchemas.requestId());
        fields.put("title", AgentMcpToolSchemas.string(1, 255));
        fields.put("data", AgentMcpToolSchemas.objectAny());
        fields.put("status", AgentMcpToolSchemas.string(1, 24));
        fields.put("sourceId", AgentMcpToolSchemas.string(1, 64));
        fields.put("size", Map.of("type", "integer", "minimum", 1, "maximum", 100));
        fields.put("cursor", AgentMcpToolSchemas.string(1, 512));
        fields.put("keyword", AgentMcpToolSchemas.string(1, 255));
        fields.put(
            "sourceType",
            AgentMcpToolSchemas.enumString(List.of("TASK", "SUBMISSION", "EXTERNAL_SESSION")));
        fields.put("createdAfter", Map.of("type", "integer", "minimum", 0));
        fields.put("createdBefore", Map.of("type", "integer", "minimum", 0));
        return AgentMcpToolSchemas.object(fields, List.of("action", "projectId"));
      }

      public Object execute(Map<String, Object> args) {
        AgentMcpArgumentValidation.validate(inputSchema(), args);
        return service.manage(args);
      }
    };
  }
}
