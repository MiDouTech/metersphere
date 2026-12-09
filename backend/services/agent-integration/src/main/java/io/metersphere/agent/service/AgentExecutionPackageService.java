package io.metersphere.agent.service;

import io.metersphere.sdk.util.JSON;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** Persisted portable packages. Web and native MCP share this authorization boundary. */
@Service
@Transactional(rollbackFor=Exception.class)
public class AgentExecutionPackageService {
    private final JdbcTemplate jdbc;
    private final AgentExecutionReuseAccess access;
    @jakarta.annotation.Resource private ExternalExecutorService external;
    @jakarta.annotation.Resource private AgentDirectExecutionService executions;
    @jakarta.annotation.Resource private TestAssetVersionService assetVersions;
    public AgentExecutionPackageService(JdbcTemplate jdbc,AgentExecutionReuseAccess access) {
        this.jdbc=jdbc;this.access=access;
    }

    public List<Map<String,Object>> search(Map<String,Object> args) {
        String project=text(args,"projectId");
        authorize(project,false,"AI_EXECUTION:READ");
        int offset=args.get("offset") instanceof Number number?number.intValue():0;
        if(offset<0 || offset>100000)throw invalid("分页位置无效");
        var rows=jdbc.queryForList("SELECT id,name,current_version_id,revision,status,update_time FROM ai_execution_package WHERE project_id=? ORDER BY update_time DESC,id LIMIT 100 OFFSET ?",project,offset);
        return rows.stream().map(row -> {
            var result=new LinkedHashMap<String,Object>();
            result.put("id",row.get("id"));result.put("name",row.get("name"));result.put("currentVersionId",row.get("current_version_id"));
            result.put("revision",row.get("revision"));result.put("status",row.get("status"));result.put("updateTime",row.get("update_time"));
            var reasons=new ArrayList<String>();
            if(!"ACTIVE".equals(row.get("status")))reasons.add("PACKAGE_DEPRECATED");
            if(row.get("current_version_id")==null)reasons.add("NO_PUBLISHED_VERSION");
            else {
                var published=version(project,(String)row.get("current_version_id"));
                var manifest=JSON.parseObject((String)published.get("manifest_json"),Map.class);
                result.put("manifest",manifest);result.put("bundleHash",published.get("bundle_hash"));
                for(String key:List.of("engine","engineVersion","caseHash","environmentRef","role")){
                    if(args.containsKey(key) && !Objects.equals(args.get(key),manifest.get(key)))reasons.add(key+"_MISMATCH");
                }
            }
            result.put("compatibility",Map.of("state",!reasons.isEmpty()?"INCOMPATIBLE":args.keySet().containsAll(List.of("engine","engineVersion","caseHash","environmentRef","role"))?"MATCH":"UNASSESSED","reasons",reasons));
            return (Map<String,Object>)result;
        }).toList();
    }

    public Map<String,Object> getVersion(Map<String,Object> args) {
        String project=text(args,"projectId");authorize(project,false,"AI_EXECUTION:READ");
        var row=version(project,text(args,"versionId"));
        var result=new LinkedHashMap<String,Object>();
        result.put("versionId",row.get("id"));result.put("packageId",row.get("package_id"));
        result.put("manifest",JSON.parseObject((String)row.get("manifest_json"),Map.class));
        result.put("bundleHash",row.get("bundle_hash"));result.put("status",row.get("status"));
        result.put("createTime",row.get("create_time"));
        return result;
    }

    @SuppressWarnings("unchecked")
    public Map<String,Object> saveCandidate(Map<String,Object> args) {
        String project=text(args,"projectId"),actor=authorize(project,true,"AI_EXECUTION:RUN");
        jdbc.queryForList("SELECT id FROM project WHERE id=? FOR UPDATE",project);
        var prior=receipt(project,actor,"candidate_save",args);if(prior!=null)return prior;
        if(!(args.get("manifest") instanceof Map<?,?>))throw invalid("缺少执行包清单");
        var manifest=(Map<String,Object>)args.get("manifest");AgentExecutionReuseContract.validateManifest(manifest);
        if(io.metersphere.agent.security.BusinessAssetSafety.secretPath(manifest).isPresent())throw invalid("执行清单不能包含凭据实际值");
        validateAssetRefs(project,manifest);
        String name=text(args,"name");if(name.length()>255)throw invalid("名称不能超过255字");
        String packageId=(String)args.get("packageId");
        long now=System.currentTimeMillis();
        if(packageId==null) {
            packageId=UUID.randomUUID().toString();
            jdbc.update("INSERT INTO ai_execution_package(id,project_id,name,revision,status,create_time,update_time) VALUES (?,?,?,0,'ACTIVE',?,?)",packageId,project,name,now,now);
        } else {
            var rows=jdbc.queryForList("SELECT revision FROM ai_execution_package WHERE id=? AND project_id=? FOR UPDATE",packageId,project);
            if(rows.size()!=1)throw AgentBusinessAccess.denied();
            if(!(args.get("expectedRevision") instanceof Number expected) || expected.doubleValue()!=((Number)rows.getFirst().get("revision")).intValue())throw conflict();
            jdbc.update("UPDATE ai_execution_package SET name=?,revision=revision+1,update_time=? WHERE id=?",name,now,packageId);
        }
        String versionId=UUID.randomUUID().toString();
        jdbc.update("INSERT INTO ai_execution_package_version(id,package_id,project_id,manifest_json,status,actor_id,create_time) VALUES (?,?,?,?,'CANDIDATE',?,?)",versionId,packageId,project,canonical(manifest),actor,now);
        var result=Map.<String,Object>of("packageId",packageId,"versionId",versionId,"status","CANDIDATE");
        saveReceipt(project,actor,"candidate_save",args,result);return result;
    }

    public Map<String,Object> getReceipt(Map<String,Object> args) {
        String project=text(args,"projectId"),actor=authorize(project,false,"AI_EXECUTION:READ");
        var rows=jdbc.queryForList("SELECT response_json FROM ai_execution_reuse_receipt WHERE project_id=? AND actor_id=? AND operation=? AND request_id=?",project,actor,text(args,"operation"),text(args,"requestId"));
        return rows.isEmpty()?Map.of("status","UNKNOWN"):Map.of("status","COMMITTED","result",JSON.parseObject((String)rows.getFirst().get("response_json"),Map.class));
    }

    @SuppressWarnings("unchecked")
    public Map<String,Object> publish(Map<String,Object> args) {
        String project=text(args,"projectId"),actor=authorize(project,true,"AI_EXECUTION:PUBLISH");
        lockProject(project);var prior=receipt(project,actor,"publish",args);if(prior!=null)return prior;
        var version=version(project,text(args,"versionId"));
        if(!"CANDIDATE".equals(version.get("status")) || version.get("bundle_hash")==null)throw invalid("请先上传完整候选包并完成验证");
        String session=text(args,"validationSessionId");external.requireSessionReference(project,session);
        var runs=jdbc.queryForList("SELECT phase,outcome FROM agent_run_lifecycle WHERE session_id=?",session);
        if(runs.size()!=1 || !"TERMINAL".equals(runs.getFirst().get("phase")) || !"SUCCESS".equals(runs.getFirst().get("outcome")))throw invalid("验证运行必须已结束且全部通过");
        var progress=jdbc.queryForList("SELECT state_json FROM ai_execution_reuse_progress WHERE project_id=? AND source_type='EXTERNAL_SESSION' AND source_id=?",project,session);
        if(progress.size()!=1)throw invalid("缺少验证运行的包版本及结果记录");
        var state=JSON.parseObject((String)progress.getFirst().get("state_json"),Map.class);
        if(!(state.get("packageValidation") instanceof Map<?,?>))throw invalid("缺少执行包验证记录");
        var validation=(Map<String,Object>)state.get("packageValidation");
        var manifest=JSON.parseObject((String)version.get("manifest_json"),Map.class);
        if(!Objects.equals(validation.get("versionId"),version.get("id")) || !Objects.equals(validation.get("sha256"),version.get("bundle_hash")) || !Boolean.TRUE.equals(validation.get("passed")))throw invalid("验证记录与候选文件不匹配");
        for(String key:List.of("engine","engineVersion","caseHash","environmentRef","role"))if(!Objects.equals(validation.get(key),manifest.get(key)))throw invalid("验证环境或用例版本与执行包不匹配");
        String submission=text(validation,"submissionId"),caseId=text(validation,"caseId");
        Long linked=jdbc.queryForObject("SELECT COUNT(*) FROM agent_run_submission WHERE session_id=? AND submission_id=?",Long.class,session,submission);
        if(linked==null || linked!=1)throw invalid("验证提交未关联当前运行");
        var report=executions.reportForPackage(Map.of("projectId",project,"caseId",caseId,"submissionId",submission));
        if(!"SUCCESS".equals(report.get("result")) || !"ACCEPTED".equals(report.get("gateStatus")) || !manifest.get("caseHash").equals(report.get("contentHash")))throw invalid("验证提交未通过或不匹配当前用例版本");
        var facts=new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(report.get("facts"));
        if(!facts.path("intent").path("packageVersionId").asText().equals(version.get("id")) || !facts.path("intent").path("bundleHash").asText().equals(version.get("bundle_hash")))throw invalid("验证提交没有固定当前执行包和文件版本");
        var assertions=facts.path("assertionResults");
        if(!assertions.isArray() || assertions.isEmpty())throw invalid("验证提交缺少断言覆盖记录");
        var assertionList=new com.fasterxml.jackson.databind.ObjectMapper().convertValue(assertions,List.class);
        AgentExecutionReuseContract.validateCoverage(assertionList,facts.path("definition").path("steps").size());
        if(!"SUCCESS".equals(AgentExecutionReuseContract.caseResult(((List<Map<String,Object>>)assertionList).stream().map(a->AgentExecutionReuseContract.text(a,"status")).toList())))throw invalid("验证提交存在失败或未验证断言");
        if(!AgentExecutionReuseContract.pendingReconciliation(state).isEmpty())throw invalid("验证运行仍存在结果不明的业务操作");
        String packageId=(String)version.get("package_id");var rows=jdbc.queryForList("SELECT revision FROM ai_execution_package WHERE id=? AND project_id=? FOR UPDATE",packageId,project);
        int revision=((Number)rows.getFirst().get("revision")).intValue();
        if(!(args.get("expectedRevision") instanceof Number expected) || expected.doubleValue()!=revision)throw conflict();
        jdbc.update("UPDATE ai_execution_package_version SET status='PUBLISHED',validation_source_json=? WHERE id=?",canonical(Map.of("sourceType","EXTERNAL_SESSION","sourceId",session)),version.get("id"));
        jdbc.update("UPDATE ai_execution_package SET current_version_id=?,revision=revision+1,update_time=? WHERE id=?",version.get("id"),System.currentTimeMillis(),packageId);
        var result=Map.<String,Object>of("packageId",packageId,"versionId",version.get("id"),"revision",revision+1,"status","PUBLISHED");
        saveReceipt(project,actor,"publish",args,result);return result;
    }

    public Map<String,Object> changeStatus(Map<String,Object> args){
        String project=text(args,"projectId"),actor=authorize(project,true,"AI_EXECUTION:PUBLISH");
        lockProject(project);var prior=receipt(project,actor,"status_update",args);if(prior!=null)return prior;
        String status=text(args,"status"),id=text(args,"packageId");text(args,"reason");
        if(!Set.of("ACTIVE","DEPRECATED").contains(status))throw invalid("执行包状态无效");
        int revision=integer(args,"expectedRevision",0,Integer.MAX_VALUE);
        if(jdbc.update("UPDATE ai_execution_package SET status=?,revision=revision+1,update_time=? WHERE id=? AND project_id=? AND revision=?",status,System.currentTimeMillis(),id,project,revision)!=1)throw conflict();
        var result=Map.<String,Object>of("packageId",id,"status",status,"revision",revision+1);saveReceipt(project,actor,"status_update",args,result);return result;
    }

    public Map<String,Object> rollback(Map<String,Object> args){
        String project=text(args,"projectId"),actor=authorize(project,true,"AI_EXECUTION:PUBLISH");
        lockProject(project);var prior=receipt(project,actor,"rollback",args);if(prior!=null)return prior;
        text(args,"reason");var version=version(project,text(args,"versionId"));
        if(!"PUBLISHED".equals(version.get("status")))throw invalid("只能回滚到已验证发布的历史版本");
        int revision=integer(args,"expectedRevision",0,Integer.MAX_VALUE);
        if(jdbc.update("UPDATE ai_execution_package SET current_version_id=?,revision=revision+1,update_time=? WHERE id=? AND project_id=? AND revision=?",version.get("id"),System.currentTimeMillis(),version.get("package_id"),project,revision)!=1)throw conflict();
        var result=Map.<String,Object>of("packageId",version.get("package_id"),"versionId",version.get("id"),"revision",revision+1);saveReceipt(project,actor,"rollback",args,result);return result;
    }

    public List<Map<String,Object>> listVersions(Map<String,Object> args){
        String project=text(args,"projectId");authorize(project,false,"AI_EXECUTION:READ");
        int offset=args.containsKey("offset")?integer(args,"offset",0,100000):0;
        return jdbc.queryForList("SELECT id AS versionId,status,bundle_hash AS bundleHash,create_time AS createTime FROM ai_execution_package_version WHERE project_id=? AND package_id=? ORDER BY create_time DESC,id LIMIT 100 OFFSET ?",project,text(args,"packageId"),offset);
    }

    public Map<String,Object> prepareUpload(Map<String,Object> args) {
        String project=text(args,"projectId"),actor=authorize(project,true,"AI_EXECUTION:RUN");
        lockProject(project);var prior=receipt(project,actor,"upload_prepare",args);if(prior!=null)return prior;
        String versionId=text(args,"versionId");requireCandidate(version(project,versionId),actor);
        int size=integer(args,"size",1,10*1024*1024);String hash=text(args,"sha256");
        if(!hash.matches("[a-f0-9]{64}"))throw invalid("文件校验值无效");
        String id=UUID.randomUUID().toString();long now=System.currentTimeMillis();
        jdbc.update("INSERT INTO ai_execution_package_upload(id,project_id,version_id,actor_id,expected_hash,expected_size,received_size,status,expire_time,create_time) VALUES (?,?,?,?,?,?,0,'UPLOADING',?,?)",id,project,versionId,actor,hash,size,now+86400000,now);
        var result=Map.<String,Object>of("uploadId",id,"chunkSize",65536,"expireTime",now+86400000);
        saveReceipt(project,actor,"upload_prepare",args,result);return result;
    }

    public Map<String,Object> uploadChunk(Map<String,Object> args) {
        String project=text(args,"projectId"),actor=authorize(project,true,"AI_EXECUTION:RUN");
        lockProject(project);var prior=receipt(project,actor,"upload_chunk",args);if(prior!=null)return prior;
        var upload=ownedUpload(project,text(args,"uploadId"),actor);byte[] bytes;
        try{if(!(args.get("base64") instanceof String encoded) || encoded.isBlank() || encoded.length()>87384)throw invalid("上传块大小无效");bytes=Base64.getDecoder().decode(encoded);}catch(IllegalArgumentException error){throw invalid("上传块编码无效");}
        if(bytes.length==0 || bytes.length>65536 || !DigestUtils.sha256Hex(bytes).equals(text(args,"sha256")))throw invalid("上传块校验失败");
        int received=((Number)upload.get("received_size")).intValue(),offset=integer(args,"offset",0,10*1024*1024);
        if(offset!=received)throw conflict();
        if(received+bytes.length>((Number)upload.get("expected_size")).intValue())throw invalid("上传内容超过声明大小");
        jdbc.update("INSERT INTO ai_execution_package_chunk(upload_id,chunk_offset,chunk_hash,payload) VALUES (?,?,?,?)",upload.get("id"),offset,text(args,"sha256"),bytes);
        jdbc.update("UPDATE ai_execution_package_upload SET received_size=? WHERE id=?",received+bytes.length,upload.get("id"));
        var result=Map.<String,Object>of("uploadId",upload.get("id"),"nextOffset",received+bytes.length);
        saveReceipt(project,actor,"upload_chunk",args,result);return result;
    }

    @SuppressWarnings("unchecked")
    public Map<String,Object> completeUpload(Map<String,Object> args) {
        String project=text(args,"projectId"),actor=authorize(project,true,"AI_EXECUTION:RUN");
        lockProject(project);var prior=receipt(project,actor,"upload_complete",args);if(prior!=null)return prior;
        var upload=ownedUpload(project,text(args,"uploadId"),actor);
        var content=new java.io.ByteArrayOutputStream();
        for(var chunk:jdbc.queryForList("SELECT chunk_offset,payload FROM ai_execution_package_chunk WHERE upload_id=? ORDER BY chunk_offset",upload.get("id"))){
            if(((Number)chunk.get("chunk_offset")).intValue()!=content.size())throw invalid("上传块不连续");
            content.writeBytes((byte[])chunk.get("payload"));
        }
        byte[] bytes=content.toByteArray();
        if(bytes.length!=((Number)upload.get("expected_size")).intValue() || !DigestUtils.sha256Hex(bytes).equals(upload.get("expected_hash")))throw invalid("文件大小或完整性校验失败");
        var version=version(project,(String)upload.get("version_id"));requireCandidate(version,actor);
        var manifest=JSON.parseObject((String)version.get("manifest_json"),Map.class);
        validateArchive(bytes,text(manifest,"entrypoint"));
        if(version.get("bundle_hash")!=null)throw conflict();
        jdbc.update("UPDATE ai_execution_package_version SET bundle_hash=?,bundle_bytes=? WHERE id=?",upload.get("expected_hash"),bytes,version.get("id"));
        jdbc.update("UPDATE ai_execution_package_upload SET status='COMPLETED' WHERE id=?",upload.get("id"));
        jdbc.update("DELETE FROM ai_execution_package_chunk WHERE upload_id=?",upload.get("id"));
        var result=Map.<String,Object>of("versionId",version.get("id"),"sha256",upload.get("expected_hash"),"size",bytes.length);
        saveReceipt(project,actor,"upload_complete",args,result);return result;
    }

    public Map<String,Object> download(Map<String,Object> args) {
        String project=text(args,"projectId");authorize(project,false,"AI_EXECUTION:READ");
        var version=version(project,text(args,"versionId"));
        if(!(version.get("bundle_bytes") instanceof byte[] bytes))throw invalid("执行包文件尚未上传");
        if(args.get("expectedHash")!=null && !Objects.equals(args.get("expectedHash"),version.get("bundle_hash")))throw conflict();
        int offset=args.containsKey("offset")?integer(args,"offset",0,bytes.length):0;
        int end=Math.min(offset+65536,bytes.length);
        return Map.of("base64",Base64.getEncoder().encodeToString(Arrays.copyOfRange(bytes,offset,end)),"nextOffset",end,"eof",end==bytes.length,"sha256",version.get("bundle_hash"),"size",bytes.length);
    }

    public Map<String,Object> getUpload(Map<String,Object> args) {
        String project=text(args,"projectId"),actor=authorize(project,false,"AI_EXECUTION:READ");
        var rows=jdbc.queryForList("SELECT id,status,received_size,expected_size,expire_time FROM ai_execution_package_upload WHERE id=? AND project_id=? AND actor_id=?",text(args,"uploadId"),project,actor);
        if(rows.size()!=1)throw AgentBusinessAccess.denied();return rows.getFirst();
    }

    public Map<String,Object> cancelUpload(Map<String,Object> args) {
        String project=text(args,"projectId"),actor=authorize(project,true,"AI_EXECUTION:RUN");
        lockProject(project);var prior=receipt(project,actor,"upload_cancel",args);if(prior!=null)return prior;
        jdbc.update("DELETE FROM ai_execution_package_chunk WHERE upload_id IN (SELECT id FROM ai_execution_package_upload WHERE id=? AND project_id=? AND actor_id=? AND status='UPLOADING')",text(args,"uploadId"),project,actor);
        jdbc.update("UPDATE ai_execution_package_upload SET status='CANCELED',received_size=0 WHERE id=? AND project_id=? AND actor_id=? AND status='UPLOADING'",text(args,"uploadId"),project,actor);
        var result=Map.<String,Object>of("uploadId",text(args,"uploadId"),"status","CANCELED_OR_ALREADY_CLOSED");
        saveReceipt(project,actor,"upload_cancel",args,result);return result;
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=3600000)
    public void expireUploads(){
        long now=System.currentTimeMillis();
        for(String id:jdbc.queryForList("SELECT id FROM ai_execution_package_upload WHERE status='UPLOADING' AND expire_time<? ORDER BY expire_time LIMIT 100",String.class,now)){
            jdbc.update("DELETE FROM ai_execution_package_chunk WHERE upload_id IN (SELECT id FROM ai_execution_package_upload WHERE id=? AND status='UPLOADING' AND expire_time<?)",id,now);
            jdbc.update("UPDATE ai_execution_package_upload SET status='EXPIRED',received_size=0 WHERE id=? AND status='UPLOADING' AND expire_time<?",id,now);
        }
    }

    private void lockProject(String project){jdbc.queryForList("SELECT id FROM project WHERE id=? FOR UPDATE",project);}
    private void validateAssetRefs(String project,Map<String,Object> manifest){
        if(!manifest.containsKey("assetRefs"))return;
        if(!(manifest.get("assetRefs") instanceof List<?> refs) || refs.size()>100)throw invalid("资产版本引用格式无效");
        var typed=new ArrayList<io.metersphere.agent.dto.TestAssetRefDTO>();
        for(Object value:refs){
            if(!(value instanceof Map<?,?>))throw invalid("资产引用需包含类型、标识和固定版本");
            @SuppressWarnings("unchecked") var ref=(Map<String,Object>)value;
            String type=text(ref,"assetType"),id=text(ref,"assetId"),version=text(ref,"versionId");
            if(!Set.of("PAGE_OBJECT","BUSINESS_FLOW").contains(type) || id.length()>64 || version.length()>64)throw invalid("仅支持当前项目的页面对象和业务流固定版本");
            var item=new io.metersphere.agent.dto.TestAssetRefDTO();item.setAssetType(type);item.setAssetId(id);item.setVersionId(version);typed.add(item);
        }
        assetVersions.freezeVersions(project,typed);
    }
    private void requireCandidate(Map<String,Object> version,String actor){if(!"CANDIDATE".equals(version.get("status")) || !actor.equals(version.get("actor_id")))throw invalid("仅候选创建者可上传文件");}
    private Map<String,Object> ownedUpload(String project,String id,String actor){
        var rows=jdbc.queryForList("SELECT * FROM ai_execution_package_upload WHERE id=? AND project_id=? AND actor_id=? FOR UPDATE",id,project,actor);
        if(rows.size()!=1)throw AgentBusinessAccess.denied();var row=rows.getFirst();
        if(!"UPLOADING".equals(row.get("status")) || ((Number)row.get("expire_time")).longValue()<=System.currentTimeMillis())throw invalid("上传已结束或过期");return row;
    }
    private static int integer(Map<String,Object> args,String key,int min,int max){
        Object value=args.get(key);if(!(value instanceof Number number) || number.doubleValue()!=number.intValue() || number.intValue()<min || number.intValue()>max)throw invalid("数值字段无效："+key);return ((Number)value).intValue();
    }
    static void validateArchive(byte[] bytes,String entrypoint){
        var names=new HashSet<String>();long total=0;
        try(var zip=new org.apache.commons.compress.archivers.zip.ZipFile(new org.apache.commons.compress.utils.SeekableInMemoryByteChannel(bytes))){
            var entries=zip.getEntries();byte[] buffer=new byte[8192];
            while(entries.hasMoreElements()){
                var entry=entries.nextElement();
                if(entry.isUnixSymlink() || !zip.canReadEntryData(entry))throw invalid("执行包包含不支持的链接或加密条目");
                String name=entry.getName();String path=entry.isDirectory()?name.replaceFirst("/$",""):name;
                if(names.size()>=1000 || !names.add(name) || path.isBlank() || path.startsWith("/") || path.contains("\\") || path.contains(":") || Arrays.stream(path.split("/",-1)).anyMatch(p->p.isBlank() || p.equals(".") || p.equals("..")))throw invalid("压缩包包含无效路径或重复文件");
                if(path.matches("(?i).*(^|/)(node_modules|\\.git|auth-state\\.json|storageState\\.json|\\.env)(/.*)?$"))throw invalid("执行包包含依赖目录或私密配置");
                var content=new java.io.ByteArrayOutputStream();
                try(var input=zip.getInputStream(entry)){
                    int count;while((count=input.read(buffer))!=-1){total+=count;if(total>50L*1024*1024 || content.size()+count>10*1024*1024)throw invalid("执行包解压大小超过限制");content.write(buffer,0,count);}
                }
                if(io.metersphere.agent.security.BusinessAssetSafety.containsSecret(content.toString(java.nio.charset.StandardCharsets.UTF_8)))throw invalid("执行包包含凭据实际值，请改用运行时配置引用");
            }
        }catch(java.io.IOException error){throw invalid("执行包必须是有效 ZIP 文件");}
        if(!names.contains(entrypoint))throw invalid("压缩包中缺少声明的执行入口");
    }

    Map<String,Object> version(String project,String versionId) {
        var rows=jdbc.queryForList("SELECT * FROM ai_execution_package_version WHERE id=? AND project_id=?",versionId,project);
        if(rows.size()!=1)throw AgentBusinessAccess.denied();return rows.getFirst();
    }
    String authorize(String project,boolean write,String permission) {
        return access.authorize(project,write,permission,write?"EXECUTION_WRITE":"EXECUTION_READ");
    }
    @SuppressWarnings("unchecked")
    Map<String,Object> receipt(String project,String actor,String operation,Map<String,Object> args) {
        String request=text(args,"requestId");if(request.length()>128)throw invalid("请求标识过长");
        var rows=jdbc.queryForList("SELECT input_hash,response_json FROM ai_execution_reuse_receipt WHERE project_id=? AND actor_id=? AND operation=? AND request_id=?",project,actor,operation,request);
        if(rows.isEmpty())return null;
        if(!DigestUtils.sha256Hex(canonical(args)).equals(rows.getFirst().get("input_hash")))throw conflict();
        return JSON.parseObject((String)rows.getFirst().get("response_json"),Map.class);
    }
    void saveReceipt(String project,String actor,String operation,Map<String,Object> args,Map<String,Object> result) {
        jdbc.update("INSERT INTO ai_execution_reuse_receipt(id,project_id,actor_id,operation,request_id,input_hash,response_json,create_time) VALUES (?,?,?,?,?,?,?,?)",UUID.randomUUID().toString(),project,actor,operation,text(args,"requestId"),DigestUtils.sha256Hex(canonical(args)),canonical(result),System.currentTimeMillis());
    }
    static String canonical(Object value) { return JSON.toJSONString(sorted(value)); }
    private static Object sorted(Object value) {
        if(value instanceof Map<?,?> map) {var result=new TreeMap<String,Object>();map.forEach((k,v)->result.put(String.valueOf(k),sorted(v)));return result;}
        if(value instanceof List<?> list)return list.stream().map(AgentExecutionPackageService::sorted).toList();
        return value;
    }
    static String text(Map<String,Object> args,String key){return AgentExecutionReuseContract.text(args,key);}
    static BusinessGovernanceException invalid(String message){return new BusinessGovernanceException("EXECUTION_PACKAGE_VALIDATION",message);}
    static BusinessGovernanceException conflict(){return new BusinessGovernanceException("EXECUTION_PACKAGE_CONFLICT","内容或版本已变化，请回读后重试");}
}
