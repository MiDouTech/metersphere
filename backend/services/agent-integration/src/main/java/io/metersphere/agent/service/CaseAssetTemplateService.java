package io.metersphere.agent.service;
import io.metersphere.functional.asset.service.CaseAssetFailureDiagnostics;
import io.metersphere.functional.service.FunctionalCaseFileService;
import io.metersphere.functional.service.FunctionalCaseXmindService;
import io.metersphere.sdk.exception.MSException;
import java.io.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
@Service
public class CaseAssetTemplateService {
 public static final int MAX_BYTES=30*1024*1024;
 public record Template(byte[] bytes,String fileName,String contentType){}
 private final GlobalAssetAccess global;private final JdbcTemplate jdbc;private final FunctionalCaseFileService excel;private final FunctionalCaseXmindService xmind;
 public CaseAssetTemplateService(GlobalAssetAccess global,JdbcTemplate jdbc,FunctionalCaseFileService excel,FunctionalCaseXmindService xmind){this.global=global;this.jdbc=jdbc;this.excel=excel;this.xmind=xmind;}
 public Template template(String sourceProjectId,String catalogId,String type){return generate(sourceProjectId,catalogId,type,MAX_BYTES);}
 public Template templateForTool(String sourceProjectId,String catalogId,String type){return generate(sourceProjectId,catalogId,type,65536);}
 private Template generate(String sourceProjectId,String catalogId,String type,int limit){
  if(!Set.of("Excel","Xmind").contains(Objects.toString(type,""))||catalogId==null||catalogId.isBlank())throw new MSException("AGENT_VALIDATION_ERROR");
  var scope=global.authorize(sourceProjectId,"CASE_ASSET:READ");
  var projects=jdbc.queryForList("SELECT p.id FROM case_asset_catalog c JOIN functional_case_module m ON CAST(m.id AS BINARY(256))=CAST(c.hub_module_id AS BINARY(256)) JOIN project p ON CAST(p.id AS BINARY(256))=CAST(m.project_id AS BINARY(256)) WHERE c.id=? AND c.organization_id=? AND p.organization_id=? AND c.deleted=0 AND p.deleted=0 AND p.enable=1",String.class,catalogId,scope.organizationId(),scope.organizationId());
  if(projects.size()!=1)throw AgentBusinessAccess.denied();
  var sink=new LimitedOutput(limit);
  try {
   if(type.equals("Excel"))excel.writeExcelTemplate(projects.getFirst(),sink);else xmind.writeXmindTemplate(projects.getFirst(),sink);
  }catch(Exception error){
   CaseAssetFailureDiagnostics.record("ASSET_TEMPLATE",UUID.randomUUID().toString(),error);
   throw new MSException(sink.exceeded?(limit==MAX_BYTES?"用例模板超过30MB限制":"用例模板超过工具返回预算，请在页面下载"):"用例模板暂时无法生成，请稍后重试");
  }
  if(sink.size()==0)throw new MSException("用例模板暂时无法生成，请稍后重试");
  return new Template(sink.bytes(),"case-assets-template."+(type.equals("Excel")?"xlsx":"xmind"),type.equals("Excel")?"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet":"application/octet-stream");
 }
 static final class LimitedOutput extends OutputStream {
  private final int limit;private final ByteArrayOutputStream bytes=new ByteArrayOutputStream();boolean exceeded;
  LimitedOutput(int limit){this.limit=limit;}
  private void reserve(int length)throws IOException{if(length<0||length>limit-bytes.size()){exceeded=true;throw new IOException("Template output budget exceeded");}}
  @Override public void write(int value)throws IOException{reserve(1);bytes.write(value);}
  @Override public void write(byte[] value,int offset,int length)throws IOException{Objects.checkFromIndexSize(offset,length,value.length);reserve(length);bytes.write(value,offset,length);}
  int size(){return bytes.size();}byte[] bytes(){return bytes.toByteArray();}
 }
}
