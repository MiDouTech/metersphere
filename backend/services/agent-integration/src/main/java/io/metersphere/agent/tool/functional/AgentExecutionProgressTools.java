package io.metersphere.agent.tool.functional;

import io.metersphere.agent.service.AgentExecutionProgressService;
import io.metersphere.agent.tool.*;
import org.springframework.context.annotation.*;
import java.util.*;

@Configuration
public class AgentExecutionProgressTools {
    @Bean public AgentMcpToolHandler executionProgressSave(AgentExecutionProgressService service){return handler(service,"save");}
    @Bean public AgentMcpToolHandler executionProgressGet(AgentExecutionProgressService service){return handler(service,"get");}
    @Bean public AgentMcpToolHandler executionProgressClaim(AgentExecutionProgressService service){return handler(service,"claim");}
    @Bean public AgentMcpToolHandler executionProgressRelease(AgentExecutionProgressService service){return handler(service,"release");}
    @Bean public AgentMcpToolHandler executionProgressEvents(AgentExecutionProgressService service){return handler(service,"events");}
    private AgentMcpToolHandler handler(AgentExecutionProgressService service,String action){
        boolean write=!Set.of("get","events").contains(action);
        return new AgentMcpToolHandler(){
            public String name(){return "metersphere.execution_progress."+action;}
            public String requiredScope(){return write?"AI_EXECUTION_RUN":"AI_EXECUTION_READ";}
            public String description(){return switch(action){
                case "claim" -> "Claim or renew exclusive recovery ownership of an external session for 120 seconds using a private random ownerKey. Does not execute business actions.";
                case "release" -> "Release current external recovery ownership with the same ownerKey; preserves progress and business data.";
                case "events" -> "Read at most 100 immutable progress revision summaries; continue afterRevision from the last row.";
                case "save" -> "Persist frequent progress with CAS and stable requestId without releasing the task lease. External sessions require active ownerKey; reconcile unknown side effects before replay.";
                default -> "Read authorized durable progress and pending reconciliation actions for the same source; does not create or resume a run.";
            };}
            public Map<String,Object> inputSchema(){
                var fields=new LinkedHashMap<String,Object>();
                fields.put("projectId",AgentMcpToolSchemas.string(1,64));fields.put("sourceId",AgentMcpToolSchemas.string(1,64));
                fields.put("sourceType",AgentMcpToolSchemas.enumString(List.of("TASK","EXTERNAL_SESSION")));
                var required=new ArrayList<String>(fields.keySet());
                if(action.equals("events"))fields.put("afterRevision",Map.of("type","integer","minimum",0));
                if(action.equals("claim") || action.equals("release")){
                    fields.put("ownerKey",AgentMcpToolSchemas.string(32,128));required.add("ownerKey");
                } else if(write){
                    fields.put("requestId",AgentMcpToolSchemas.requestId());fields.put("expectedRevision",Map.of("type","integer","minimum",0));
                    fields.put("state",AgentMcpToolSchemas.objectAny());required.addAll(List.of("requestId","expectedRevision","state"));
                    fields.put("leaseId",AgentMcpToolSchemas.string(1,64));fields.put("leaseToken",AgentMcpToolSchemas.string(1,256));
                    fields.put("ownerKey",AgentMcpToolSchemas.string(32,128));
                }
                return AgentMcpToolSchemas.object(fields,required);
            }
            public Map<String,Object> annotations(){return AgentMcpToolSchemas.annotations(requiredScope(),!write,false,true);}
            public Object execute(Map<String,Object> args){return switch(action){case "save"->service.save(args);case "claim"->service.claim(args);case "release"->service.release(args);case "events"->service.events(args);default->service.get(args);};}
        };
    }
}
