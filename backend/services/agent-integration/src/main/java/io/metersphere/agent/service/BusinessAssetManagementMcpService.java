package io.metersphere.agent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.metersphere.agent.dto.BusinessAssetSubmission;
import io.metersphere.sdk.exception.MSException;
import java.util.*;
import org.springframework.stereotype.Service;

/** Browser management operations with fresh authorization before atomic receipt replay. */
@Service
public class BusinessAssetManagementMcpService {
 @org.springframework.beans.factory.annotation.Value("${agent.mcp.business-writes-enabled:true}")
 private boolean writesEnabled=true;
  @jakarta.annotation.Resource private ExternalExecutorService executor;
  private final BusinessAssetService service;
  private final AgentOperationExecutor operations;
  private final ObjectMapper mapper;
  private final jakarta.validation.Validator validator;
  public BusinessAssetManagementMcpService(BusinessAssetService service, AgentOperationExecutor operations,ObjectMapper mapper,jakarta.validation.Validator validator) {
    this.service=service;this.operations=operations;this.mapper=mapper;this.validator=validator;
  }
  public Object execute(Map<String,Object> args) {
    String project=text(args,"sourceProjectId"),action=text(args,"action");
    if(action.equals("evidence"))return executor.evidence(project,text(args,"id"));
    if(action.equals("list"))return service.list(project,Objects.toString(args.get("keyword"),""),Boolean.TRUE.equals(args.get("archived")));
    if(action.equals("legacy_inventory"))return service.unassignedLegacy(project);
    if(action.equals("versions"))return service.versions(project,text(args,"id"));
    if(!Set.of("legacy_import","merge","select_version","archive").contains(action))throw new MSException("AGENT_VALIDATION_ERROR");
    if(!Boolean.TRUE.equals(args.get("confirm")))throw new MSException("操作需要明确确认");
    var identity=service.globalAccess().context(project);
    var receiptArgs=new LinkedHashMap<>(args);receiptArgs.put("_replayOrganization",identity.organizationId());receiptArgs.put("_replayActor",identity.actorId());
    return operations.execute("business_asset.manage."+action,text(args,"requestId"),receiptArgs,Map.class,
      ()->{
        service.authorize(project,true);
        if(action.equals("legacy_import"))service.unassignedLegacy(project);
        else service.detail(project,text(args,"id"));
        if(action.equals("merge")){
          BusinessAssetSubmission target=mapper.convertValue(args.get("data"),BusinessAssetSubmission.class);
          if(!validator.validate(target).isEmpty()||!project.equals(target.projectId()))throw new MSException("AGENT_VALIDATION_ERROR");
          if("UPDATE".equals(target.operation()))service.detail(project,target.assetId());
        }
      },
      ()->{
        if(!writesEnabled)throw new MSException("MCP_BUSINESS_WRITE_DISABLED");
        String id=text(args,"id");
        return switch(action) {
          case "legacy_import" -> new LinkedHashMap<>(service.importUnassignedLegacy(project,id));
          case "merge" -> {
            BusinessAssetSubmission submission=mapper.convertValue(args.get("data"),BusinessAssetSubmission.class);
            if(!validator.validate(submission).isEmpty())throw new MSException("AGENT_VALIDATION_ERROR");
            if(!project.equals(submission.projectId()))throw new MSException("AGENT_VALIDATION_ERROR");
            yield service.merge(id,number(args,"revision"),submission);
          }
          case "select_version" -> {service.select(project,id,text(args,"versionId"),number(args,"revision"),text(args,"reason"));yield Map.of("selected",true);}
          case "archive" -> {if(!(args.get("archived") instanceof Boolean archived))throw new MSException("AGENT_VALIDATION_ERROR");service.archive(project,id,archived,number(args,"revision"),text(args,"reason"));yield Map.of("archived",archived);}
          default -> throw new MSException("AGENT_VALIDATION_ERROR");
        };
      });
  }
  private static String text(Map<String,Object> args,String key){if(!(args.get(key) instanceof String s)||s.isBlank())throw new MSException("AGENT_VALIDATION_ERROR");return s;}
  private static int number(Map<String,Object> args,String key){if(!(args.get(key) instanceof Number n)||n.intValue()<0)throw new MSException("AGENT_VALIDATION_ERROR");return n.intValue();}
}
