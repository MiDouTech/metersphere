package io.metersphere.agent.service;

import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.LoggerFactory;

/** Explicit transport wrapper: source context and safe SQL diagnostics, never payload or exception text. */
public final class ExecutionFlowDiagnostics {
  private ExecutionFlowDiagnostics(){}
  private static String safe(Object value){return value instanceof String s&&s.matches("[A-Za-z0-9_.:-]{1,128}")?s:"NONE";}
  public static String classification(Throwable error){
    if(error instanceof BusinessGovernanceException safe)return safe.code();
    if(error instanceof org.springframework.dao.DataAccessException)return "FLOW_STORAGE_UNAVAILABLE";
    if(error instanceof io.metersphere.sdk.exception.MSException business){
      if(business.getErrorCode() instanceof io.metersphere.agent.constants.AgentErrorCode code)return code.name();
      // Only registered permission/validation categories; arbitrary exception text is never a code.
      String code=business.getMessage();
      if(new AgentSafeErrorMapper().isRegisteredCode(code)||java.util.Set.of("AGENT_RESOURCE_NOT_ACCESSIBLE","AGENT_PERMISSION_DENIED","AUTHENTICATION_REQUIRED","AGENT_VALIDATION_ERROR",
          "AGENT_RATE_LIMITED","IDEMPOTENCY_CONFLICT","MCP_TOOL_NOT_FOUND","MCP_TOOL_FORBIDDEN",
          "QUALITY_LEGACY_SUBMIT_FORBIDDEN","IDEMPOTENCY_KEY_REQUIRED","MCP_TOOL_PROTOCOL_NOT_CONFIGURED").contains(code==null?"":code))return code;
    }
    if(error instanceof IllegalArgumentException||error instanceof jakarta.validation.ValidationException)return "AGENT_VALIDATION_ERROR";
    return "AI_EXECUTION_INTERNAL_ERROR";
  }
  public static <T> T invoke(Map<String,Object> args,String stage,Supplier<T> operation){
    try{return operation.get();}catch(RuntimeException error){
      var log=LoggerFactory.getLogger(ExecutionFlowDiagnostics.class);
      String contextTrace=org.slf4j.MDC.get("traceId");
      String trace=contextTrace!=null&&contextTrace.matches("[A-Za-z0-9_.:-]{1,128}")?contextTrace:UUID.randomUUID().toString();
      String code=classification(error);
      log.warn("EXECUTION_FLOW_CONTEXT traceId={} projectId={} sessionId={} requestId={} stage={}",trace,safe(args.get("projectId")),safe(args.get("sessionId")),safe(args.get("requestId")),safe(stage));
      io.metersphere.agent.security.AgentSafeDiagnostics.failure(log,"EXECUTION_FLOW_FAILED",safe(stage),trace,code,error);
      if(error instanceof BusinessGovernanceException b)throw b.withTraceId(trace);
      if(error instanceof org.springframework.dao.DataAccessException)throw new BusinessGovernanceException("FLOW_STORAGE_UNAVAILABLE","执行摘要暂时不可用，请稍后重试并提供追踪编号",error).withTraceId(trace);
      throw error;
    }
  }
}
