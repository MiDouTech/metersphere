package io.metersphere.agent.tool.functional;

import io.metersphere.agent.service.AgentExecutionPackageService;
import io.metersphere.agent.tool.*;
import org.springframework.context.annotation.*;
import java.util.*;
import java.util.function.Function;

@Configuration
public class AgentExecutionPackageTools {
    @Bean public AgentMcpToolHandler executionPackageSearch(AgentExecutionPackageService service){return handler("search",service::search);}
    @Bean public AgentMcpToolHandler executionPackageGet(AgentExecutionPackageService service){return handler("get",service::getVersion);}
    @Bean public AgentMcpToolHandler executionPackageCandidateSave(AgentExecutionPackageService service){return handler("candidate_save",service::saveCandidate);}
    @Bean public AgentMcpToolHandler executionPackageReceipt(AgentExecutionPackageService service){return handler("request_status",service::getReceipt);}
    @Bean public AgentMcpToolHandler executionPackagePrepareUpload(AgentExecutionPackageService service){return handler("upload_prepare",service::prepareUpload);}
    @Bean public AgentMcpToolHandler executionPackageUploadChunk(AgentExecutionPackageService service){return handler("upload_chunk",service::uploadChunk);}
    @Bean public AgentMcpToolHandler executionPackageCompleteUpload(AgentExecutionPackageService service){return handler("upload_complete",service::completeUpload);}
    @Bean public AgentMcpToolHandler executionPackageCancelUpload(AgentExecutionPackageService service){return handler("upload_cancel",service::cancelUpload);}
    @Bean public AgentMcpToolHandler executionPackageGetUpload(AgentExecutionPackageService service){return handler("upload_get",service::getUpload);}
    @Bean public AgentMcpToolHandler executionPackageDownload(AgentExecutionPackageService service){return handler("download",service::download);}
    @Bean public AgentMcpToolHandler executionPackagePublish(AgentExecutionPackageService service){return handler("publish",service::publish);}
    @Bean public AgentMcpToolHandler executionPackageStatus(AgentExecutionPackageService service){return handler("status_update",service::changeStatus);}
    @Bean public AgentMcpToolHandler executionPackageRollback(AgentExecutionPackageService service){return handler("rollback",service::rollback);}
    @Bean public AgentMcpToolHandler executionPackageVersions(AgentExecutionPackageService service){return handler("versions",service::listVersions);}

    private AgentMcpToolHandler handler(String action,Function<Map<String,Object>,Object> operation) {
        boolean read=Set.of("search","get","request_status","upload_get","download","versions").contains(action);
        return new AgentMcpToolHandler() {
            public String name(){return "metersphere.execution_package."+action;}
            public String requiredScope(){return read?"AI_EXECUTION_READ":"AI_EXECUTION_RUN";}
            public String description(){return switch(action){
                case "search" -> "Read project execution package metadata, at most 100 per offset page. Candidates are not verified or automatically executable.";
                case "get" -> "Read one immutable execution package version and manifest after fresh project authorization.";
                case "candidate_save" -> "Persist a portable execution-package.v1 candidate; stable requestId replays identical content only. This does not publish or execute code.";
                case "upload_prepare" -> "Prepare a bounded ZIP upload for an owned candidate version. Reuse requestId after a lost response.";
                case "upload_chunk" -> "Append one offset-ordered SHA256 checked base64 chunk (at most 64KiB). Stable requestId never appends twice.";
                case "upload_complete" -> "Verify complete ZIP hash, entrypoint, paths, links, secret values and expanded-size budget; attach immutable candidate bytes.";
                case "upload_cancel" -> "Cancel an owned pending upload; stored versions are preserved.";
                case "upload_get" -> "Read owned upload progress after a lost response.";
                case "download" -> "Read at most 64KiB of one immutable version with fresh authorization. Assemble and verify full SHA256.";
                case "publish" -> "Publish a bundled candidate only after a successful compatible validation session. Requires current publish permission.";
                case "rollback" -> "Move the current pointer to an already published validated version using CAS and a reason; preserve history.";
                case "status_update" -> "Activate or deprecate an execution package with CAS and an audit reason; requires publish permission.";
                case "versions" -> "Read bounded historical version metadata for one authorized package.";
                default -> "Read this actor's package write receipt. UNKNOWN is not proof of non-execution; retry only the original request.";
            };}
            public Map<String,Object> inputSchema(){
                var fields=new LinkedHashMap<String,Object>();fields.put("projectId",AgentMcpToolSchemas.string(1,64));
                var required=new ArrayList<String>(List.of("projectId"));
                if(Set.of("publish","rollback","status_update","versions").contains(action)){
                    String id=Set.of("status_update","versions").contains(action)?"packageId":"versionId";
                    fields.put(id,AgentMcpToolSchemas.string(1,64));required.add(id);
                    if(action.equals("versions"))fields.put("offset",Map.of("type","integer","minimum",0,"maximum",100000));
                    if(!read){
                        fields.put("requestId",AgentMcpToolSchemas.requestId());fields.put("expectedRevision",Map.of("type","integer","minimum",0));required.addAll(List.of("requestId","expectedRevision"));
                        if(action.equals("publish")){fields.put("validationSessionId",AgentMcpToolSchemas.string(1,64));required.add("validationSessionId");}
                        else {fields.put("reason",AgentMcpToolSchemas.string(1,500));required.add("reason");}
                        if(action.equals("status_update")){fields.put("status",AgentMcpToolSchemas.enumString(List.of("ACTIVE","DEPRECATED")));required.add("status");}
                    }
                    return AgentMcpToolSchemas.object(fields,required);
                }
                if(action.startsWith("upload_") || action.equals("download")) {
                    fields.put(action.equals("upload_prepare") || action.equals("download")?"versionId":"uploadId",AgentMcpToolSchemas.string(1,64));
                    required.add(action.equals("upload_prepare") || action.equals("download")?"versionId":"uploadId");
                    if(!read){fields.put("requestId",AgentMcpToolSchemas.requestId());required.add("requestId");}
                    if(Set.of("upload_prepare","upload_chunk").contains(action)){
                        fields.put("sha256",AgentMcpToolSchemas.string(64,64));required.add("sha256");
                    }
                    if(action.equals("upload_prepare")){fields.put("size",Map.of("type","integer","minimum",1,"maximum",10485760));required.add("size");}
                    if(action.equals("upload_chunk")){
                        fields.put("base64",AgentMcpToolSchemas.string(1,87384));required.add("base64");
                    }
                    if(action.equals("upload_chunk") || action.equals("download")){
                        fields.put("offset",Map.of("type","integer","minimum",0,"maximum",10485760));if(!read)required.add("offset");
                    }
                    if(action.equals("download"))fields.put("expectedHash",Map.of("type","string","pattern","^[a-f0-9]{64}$"));
                    return AgentMcpToolSchemas.object(fields,required);
                }
                switch(action){
                    case "search" -> {
                        fields.put("offset",Map.of("type","integer","minimum",0,"maximum",100000));
                        for(String key:List.of("engine","engineVersion","caseHash","environmentRef","role"))fields.put(key,AgentMcpToolSchemas.string(1,128));
                    }
                    case "get" -> {fields.put("versionId",AgentMcpToolSchemas.string(1,64));required.add("versionId");}
                    case "candidate_save" -> {
                        fields.put("name",AgentMcpToolSchemas.string(1,255));fields.put("manifest",AgentMcpToolSchemas.objectAny());
                        fields.put("requestId",AgentMcpToolSchemas.requestId());fields.put("packageId",AgentMcpToolSchemas.string(1,64));
                        fields.put("expectedRevision",Map.of("type","integer","minimum",0));required.addAll(List.of("name","manifest","requestId"));
                    }
                    default -> {fields.put("operation",AgentMcpToolSchemas.string(1,64));fields.put("requestId",AgentMcpToolSchemas.requestId());required.addAll(List.of("operation","requestId"));}
                }
                return AgentMcpToolSchemas.object(fields,required);
            }
            public Map<String,Object> annotations(){return AgentMcpToolSchemas.annotations(requiredScope(),read,false,true);}
            public Object execute(Map<String,Object> args){return operation.apply(args);}
        };
    }
}
