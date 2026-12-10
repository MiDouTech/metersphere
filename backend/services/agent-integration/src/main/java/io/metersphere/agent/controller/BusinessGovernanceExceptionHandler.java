package io.metersphere.agent.controller;

import io.metersphere.agent.dto.AgentApiErrorDTO;
import io.metersphere.agent.service.BusinessGovernanceException;
import io.metersphere.sdk.exception.MSException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(
    assignableTypes = {
      BusinessAssetController.class,
      BusinessAssetEvidenceController.class,
      BusinessKnowledgeController.class,
      BusinessReuseRecordController.class,
      AgentRunLifecycleController.class,
      AgentExecutionPackageController.class,
      AgentExecutionProgressController.class,
      ExecutionFlowController.class,
      AgentIntentExecutionController.class,
      SharedConfigurationController.class,
      ExternalExecutorController.class
    })
public class BusinessGovernanceExceptionHandler {
  private static final Logger LOG =
      LoggerFactory.getLogger(BusinessGovernanceExceptionHandler.class);

  @ExceptionHandler(Exception.class)
  public ResponseEntity<AgentApiErrorDTO> handle(Exception error, HttpServletRequest request) {
    String trace = trace(error, request),
        code = "BUSINESS_ASSET_INTERNAL_ERROR",
        message = "服务暂时不可用，请稍后重试并提供追踪编号";
    int status = 500;
    if (error instanceof BusinessGovernanceException safe) {
      code = safe.code();
      message = safe.getMessage();
      status = 400;
      if (code.endsWith("CONFLICT")) status = 409;
      else if (code.endsWith("NOT_ACCESSIBLE") || code.endsWith("ACCESS_DENIED") || code.endsWith("OWNERSHIP_MISMATCH")) status = 403;
      else if (code.equals("CONFIGURATION_KEY_UNAVAILABLE")) status = 503;
      else if (code.equals("FLOW_STORAGE_UNAVAILABLE")) status = 503;
    } else if (error instanceof MSException) {
      code = "RESOURCE_NOT_ACCESSIBLE";
      message = "资源不可访问，请检查项目范围与权限";
      status = 403;
    } else if (error instanceof org.springframework.web.bind.MethodArgumentNotValidException
        || error instanceof org.springframework.http.converter.HttpMessageNotReadableException
        || error instanceof org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
        || error instanceof org.springframework.web.bind.MissingServletRequestParameterException) {
      code = "VALIDATION_ERROR";
      message = "提交字段不符合要求，请检查必填项、长度和格式";
      status = 400;
    }
    io.metersphere.agent.security.AgentSafeDiagnostics.failure(
        LOG, "BUSINESS_GOVERNANCE_FAILURE", "REQUEST", trace, code, error);
    return ResponseEntity.status(status).contentType(org.springframework.http.MediaType.APPLICATION_JSON).body(new AgentApiErrorDTO(code, message, error instanceof BusinessGovernanceException safe?safe.details():Map.of(), trace));
  }

  private static String trace(Exception error,HttpServletRequest request){
    for(Object candidate:new Object[]{error instanceof BusinessGovernanceException failure?failure.traceId():null,request.getAttribute("agentTraceId"),org.slf4j.MDC.get("traceId")}){
      if(candidate instanceof String value&&value.matches("[A-Za-z0-9_.:-]{1,128}")){request.setAttribute("agentTraceId",value);return value;}
    }
    String value=UUID.randomUUID().toString();request.setAttribute("agentTraceId",value);return value;
  }
}
