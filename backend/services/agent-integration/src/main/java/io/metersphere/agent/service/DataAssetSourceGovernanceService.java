package io.metersphere.agent.service;

import io.metersphere.sdk.exception.MSException;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(rollbackFor=Exception.class)
public class DataAssetSourceGovernanceService {
 private final JdbcTemplate jdbc;
 private final GlobalAssetAccess global;
 private final AgentBusinessAccess sourceAccess;
 public DataAssetSourceGovernanceService(JdbcTemplate jdbc, GlobalAssetAccess global, AgentBusinessAccess sourceAccess) {
  this.jdbc=jdbc;this.global=global;this.sourceAccess=sourceAccess;
 }
 private boolean visible(String id,String project,GlobalAssetAccess.Scope scope) {
  var projects=jdbc.queryForList("SELECT DISTINCT s.source_project_id FROM data_asset_source s JOIN project p ON BINARY p.id=BINARY s.source_project_id WHERE BINARY s.asset_id=BINARY ? AND p.organization_id=? AND p.deleted=0 AND p.enable=1",String.class,id,scope.organizationId());
  return projects.stream().anyMatch(p -> (project==null || project.isBlank() || project.equals(p)) && sourceAccess.userHasPermission(scope.actorId(),p,"PROJECT_FILE_MANAGEMENT:READ"));
 }
 public Map<String,Object> list(String project,int page,int pageSize) {
  var scope=global.authorize(project,"TEST_DATA_ASSET:READ");
  if(page<1 || pageSize<1 || pageSize>100)throw new MSException("分页参数无效");
  var rows=jdbc.queryForList("SELECT d.id,d.name,d.revision,q.reason AS sourceReason,q.create_time AS quarantinedAt FROM data_asset d JOIN data_asset_source_quarantine q ON BINARY q.asset_id=BINARY d.id WHERE d.organization_id=? AND d.deleted=0 AND q.restored=0 ORDER BY q.create_time,d.id",scope.organizationId());
  var allowed=rows.stream().filter(r->visible(r.get("id").toString(),project,scope)).toList();
  long from=(long)(page-1)*pageSize;
  return Map.of("total",allowed.size(),"items",from>=allowed.size()?List.of():allowed.subList((int)from,(int)Math.min(from+pageSize,allowed.size())));
 }
 public void authorizeRestore(String project,String id) {
  var scope=global.authorize(project,"TEST_DATA_ASSET:READ+UPDATE");
  Long count=jdbc.queryForObject("SELECT COUNT(*) FROM data_asset d JOIN data_asset_source_quarantine q ON BINARY q.asset_id=BINARY d.id WHERE d.id=? AND d.organization_id=? AND d.deleted=0",Long.class,id,scope.organizationId());
  if(count==null || count!=1 || !visible(id,project,scope))throw AgentBusinessAccess.denied();
 }
 public Map<String,Object> restore(String project,String id,Map<String,Object> request) {
  var scope=global.authorize(project,"TEST_DATA_ASSET:READ+UPDATE");
  if(request==null || !(request.get("expectedRevision") instanceof Number n) || n.longValue()<1 || n.doubleValue()!=n.longValue())throw new MSException("请提供有效版本号");
  String requestId=Objects.toString(request.get("requestId"),"");
  if(requestId.isBlank() || requestId.length()>128)throw new MSException("请提供有效请求标识");
  jdbc.queryForList("SELECT id FROM organization WHERE id=? FOR UPDATE",scope.organizationId());
  var rows=jdbc.queryForList("SELECT d.revision,q.restored FROM data_asset d JOIN data_asset_source_quarantine q ON BINARY q.asset_id=BINARY d.id WHERE d.id=? AND d.organization_id=? AND d.deleted=0 FOR UPDATE",id,scope.organizationId());
  if(rows.size()!=1 || !visible(id,project,scope))throw AgentBusinessAccess.denied();
  long expected=((Number)request.get("expectedRevision")).longValue();
  var prior=jdbc.queryForList("SELECT asset_id,expected_revision,result_revision FROM data_asset_source_restore_request WHERE organization_id=? AND actor_id=? AND request_id=?",scope.organizationId(),scope.actorId(),requestId);
  if(!prior.isEmpty()) {
   var p=prior.getFirst();
   if(!id.equals(p.get("asset_id")) || expected!=((Number)p.get("expected_revision")).longValue())throw new MSException("请求标识已用于其他操作");
   return Map.of("id",id,"revision",p.get("result_revision"),"restored",true);
  }
  long revision=((Number)rows.getFirst().get("revision")).longValue();
  if(expected!=revision)throw new MSException("资产已更新，请刷新后重试");
  jdbc.update("UPDATE data_asset_source_quarantine SET restored=1 WHERE asset_id=?",id);
  jdbc.update("INSERT INTO data_asset_source_restore_request(organization_id,actor_id,request_id,asset_id,expected_revision,result_revision) VALUES(?,?,?,?,?,?)",scope.organizationId(),scope.actorId(),requestId,id,expected,revision);
  return Map.of("id",id,"revision",revision,"restored",true);
 }
}
