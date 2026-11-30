package io.metersphere.agent.service;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
@EnabledIfSystemProperty(named="quality.mysql",matches="true")
class DataAssetSourcePolicyMySqlTests {
 @Test void trustedIdentityExcludesOnlyArchiveDocument() throws Exception {
  var jdbc=new JdbcTemplate(new org.springframework.jdbc.datasource.SingleConnectionDataSource("jdbc:mysql://127.0.0.1:13326/quality_verify?useSSL=false&allowPublicKeyRetrieval=true","root","quality-test-only",true));
  assertEquals(Path.of(System.getProperty("quality.mysql.datadir")).toRealPath(),Path.of(jdbc.queryForObject("SELECT @@datadir",String.class)).toRealPath());
  jdbc.execute("CREATE TEMPORARY TABLE agent_execution_archive(id varchar(64),project_id varchar(64))");
  jdbc.execute("CREATE TEMPORARY TABLE file_metadata(id varchar(64),project_id varchar(64),name varchar(255))");
  jdbc.update("INSERT INTO agent_execution_archive VALUES('run','p')");
  jdbc.update("INSERT INTO file_metadata VALUES('arc-run','p','execution-run'),('user','p','execution-user'),('arc-dataset','p','execution-data-run'),('arc-run','other','execution-run')");
  assertEquals(4L,jdbc.queryForObject("SELECT COUNT(*) FROM file_metadata",Long.class));
  assertEquals(List.of("arc-dataset","arc-run","user"),jdbc.queryForList("SELECT f.id FROM file_metadata f WHERE "+DataAssetSourcePolicy.userFile("f")+" ORDER BY f.id",String.class));
 }
 @Test void migrationPreservesManualVersionsAndRestoreChecksIdentityAndRevision() throws Exception {
  var admin=new JdbcTemplate(new DriverManagerDataSource("jdbc:mysql://127.0.0.1:13326/quality_verify?useSSL=false&allowPublicKeyRetrieval=true","root","quality-test-only"));
  assertEquals(Path.of(System.getProperty("quality.mysql.datadir")).toRealPath(),Path.of(admin.queryForObject("SELECT @@datadir",String.class)).toRealPath());
  String db="source_quality_"+UUID.randomUUID().toString().replace("-","");admin.execute("CREATE DATABASE "+db);
  try {
   var jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:mysql://127.0.0.1:13326/"+db+"?useSSL=false&allowPublicKeyRetrieval=true","root","quality-test-only"));
   jdbc.execute("CREATE TABLE agent_execution_archive(id varchar(64),project_id varchar(64))");
   jdbc.execute("CREATE TABLE file_metadata(id varchar(64),project_id varchar(64))");
   jdbc.execute("CREATE TABLE organization(id varchar(64) PRIMARY KEY)");jdbc.update("INSERT INTO organization VALUES('org')");
   jdbc.execute("CREATE TABLE project(id varchar(64),organization_id varchar(64),deleted boolean,enable boolean)");
   Path root=Path.of("").toAbsolutePath();while(!Files.exists(root.resolve("backend/framework/domain")))root=root.getParent();
   for(String sql:Files.readString(root.resolve("backend/framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_160__data_assets.sql")).split(";"))if(!sql.isBlank())jdbc.execute(sql);
   jdbc.update("INSERT INTO agent_execution_archive VALUES('run','p')");jdbc.update("INSERT INTO file_metadata VALUES('arc-run','p')");jdbc.update("INSERT INTO project VALUES('p','org',0,1)");
   jdbc.update("INSERT INTO data_asset(id,organization_id,name,format,category_id,revision,current_version_id,deleted,update_time) VALUES('system','org','archive','JSON',NULL,1,'v',0,1),('manual','org','archive','JSON',NULL,2,'vm',0,1)");
   jdbc.update("INSERT INTO data_asset_version(id,asset_id,version_no,content_json,create_time,actor_id) VALUES('v','system',1,'[]',1,'actor'),('m','manual',1,'[]',1,'actor'),('vm','manual',2,'[]',2,'actor')");
   jdbc.update("INSERT INTO data_asset_source VALUES('arc-run','p','system','v')");
   // A separate genuine producer row permits the second mapped file.
   jdbc.update("INSERT INTO agent_execution_archive VALUES('manual-run','p')");jdbc.update("INSERT INTO file_metadata VALUES('arc-manual-run','p')");jdbc.update("INSERT INTO data_asset_source VALUES('arc-manual-run','p','manual','m')");
   String migration=Files.readString(root.resolve("backend/framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_168__data_asset_source_quarantine.sql"));
   for(String sql:migration.replaceAll("(?m)^--.*$", "").split(";"))if(!sql.isBlank())jdbc.execute(sql);
   jdbc.execute("CREATE TABLE data_asset_legacy_job(project_id varchar(64),family_id varchar(64),status varchar(16),error_code varchar(64),trace_id varchar(64),update_time bigint,PRIMARY KEY(project_id,family_id))");
   jdbc.execute("ALTER TABLE file_metadata ADD ref_id varchar(64), ADD type varchar(16)");
   jdbc.update("UPDATE file_metadata SET type='JSON'");
   assertEquals(0,jdbc.queryForList("SELECT COALESCE(NULLIF(f.ref_id,''),f.id) FROM file_metadata f GROUP BY COALESCE(NULLIF(f.ref_id,''),f.id) HAVING SUM(NOT ("+DataAssetSourcePolicy.userFile("f")+"))=0").size());
   jdbc.update("INSERT INTO data_asset_legacy_job VALUES('p','arc-run','RUNNING',NULL,NULL,1)");
   assertEquals(List.of("system"),jdbc.queryForList("SELECT asset_id FROM data_asset_source_quarantine",String.class));
   var global=org.mockito.Mockito.mock(GlobalAssetAccess.class);var access=org.mockito.Mockito.mock(AgentBusinessAccess.class);
   org.mockito.Mockito.when(global.authorize(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString())).thenReturn(new GlobalAssetAccess.Scope("org","actor"));
   org.mockito.Mockito.when(access.userHasPermission("actor","p","PROJECT_FILE_MANAGEMENT:READ")).thenReturn(true);
   org.mockito.Mockito.when(global.context("p")).thenReturn(new GlobalAssetAccess.Scope("org","actor"));
   var auto=new DataAssetLegacyAutoService(jdbc,global,access,org.mockito.Mockito.mock(DataAssetLegacyService.class));
   auto.status("p");
   assertEquals("SKIPPED",jdbc.queryForObject("SELECT status FROM data_asset_legacy_job",String.class));
   var service=new DataAssetSourceGovernanceService(jdbc,global,access);
   assertEquals(1,service.list("p",1,20).get("total"));
   assertThrows(Exception.class,()->service.restore("p","system",Map.of("expectedRevision",2,"requestId","r")));
   assertEquals(false,jdbc.queryForObject("SELECT restored FROM data_asset_source_quarantine",Boolean.class));
   jdbc.execute("ALTER TABLE data_asset_source_restore_request ADD CONSTRAINT reject_fault CHECK (request_id <> 'fault')");
   var tx=new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.getDataSource()));
   assertThrows(Exception.class,()->tx.execute(status->service.restore("p","system",Map.of("expectedRevision",1,"requestId","fault"))));
   assertEquals(false,jdbc.queryForObject("SELECT restored FROM data_asset_source_quarantine",Boolean.class));
   var result=service.restore("p","system",Map.of("expectedRevision",1,"requestId","r"));
   assertEquals(result,service.restore("p","system",Map.of("expectedRevision",1,"requestId","r")));
   assertThrows(Exception.class,()->service.restore("p","system",Map.of("expectedRevision",2,"requestId","r")));
   assertEquals(0,service.list("p",1,20).get("total"));
   assertEquals(3L,jdbc.queryForObject("SELECT COUNT(*) FROM data_asset_version",Long.class));
   org.mockito.Mockito.when(access.userHasPermission("actor","p","PROJECT_FILE_MANAGEMENT:READ")).thenReturn(false);
   assertThrows(Exception.class,()->service.restore("p","system",Map.of("expectedRevision",1,"requestId","r")));
  } finally {admin.execute("DROP DATABASE "+db);}
 }

}
