package io.metersphere.agent.service;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.*;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.system.domain.AgentToken;
@EnabledIfSystemProperty(named="quality.mysql",matches="true")
class TestAssetGovernanceMcpMySqlTests {
 @Test void realVersionsAndReceiptsCommitReplayAndRollbackWithoutChangingFrozenSnapshots()throws Exception{
  String schema="gov_version_"+UUID.randomUUID().toString().replace("-","");
  var admin=new org.springframework.jdbc.core.JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource("jdbc:mysql://127.0.0.1:13326/?useSSL=false&allowPublicKeyRetrieval=true","root","quality-test-only"));
  admin.execute("CREATE DATABASE "+schema+" CHARACTER SET utf8mb4");
  try{
    var ds=new org.springframework.jdbc.datasource.DriverManagerDataSource("jdbc:mysql://127.0.0.1:13326/"+schema+"?useSSL=false&allowPublicKeyRetrieval=true","root","quality-test-only");
    var jdbc=new org.springframework.jdbc.core.JdbcTemplate(ds);
    jdbc.execute("CREATE TABLE agent_token(id VARCHAR(64),user_id VARCHAR(64),enable BOOLEAN,status VARCHAR(32),scopes TEXT,project_ids TEXT,revoked_at BIGINT,expire_time BIGINT)");
    jdbc.execute("CREATE TABLE user(id VARCHAR(64),enable BOOLEAN,deleted BOOLEAN)");
    jdbc.execute("CREATE TABLE organization(id VARCHAR(64),enable BOOLEAN,deleted BOOLEAN)");
    jdbc.execute("CREATE TABLE project(id VARCHAR(64),organization_id VARCHAR(64),enable BOOLEAN,deleted BOOLEAN)");
    jdbc.execute("CREATE TABLE user_role(id VARCHAR(64),enabled BOOLEAN,type VARCHAR(32))");
    jdbc.execute("CREATE TABLE user_role_relation(user_id VARCHAR(64),role_id VARCHAR(64),source_id VARCHAR(64))");
    jdbc.execute("CREATE TABLE user_role_permission(role_id VARCHAR(64),permission_id VARCHAR(64))");
    jdbc.update("INSERT INTO agent_token VALUES('token','actor',TRUE,'ACTIVE','', '[\"p\"]',NULL,NULL)");
    jdbc.update("INSERT INTO user VALUES('actor',TRUE,FALSE)");jdbc.update("INSERT INTO organization VALUES('org',TRUE,FALSE)");
    jdbc.update("INSERT INTO project VALUES('p','org',TRUE,FALSE),('outside','org',TRUE,FALSE)");
    jdbc.update("INSERT INTO user_role VALUES('writer',TRUE,'ORGANIZATION')");
    jdbc.update("INSERT INTO user_role_relation VALUES('actor','writer','org')");
    jdbc.update("INSERT INTO user_role_permission VALUES('writer','TEST_ASSET_VERSION:MANAGE'),('writer','FUNCTIONAL_CASE_AI:READ')");
    var token=new AgentToken();token.setId("token");token.setUserId("actor");token.setScopes("");AgentTokenContext.set(token);
    var global=new GlobalAssetAccess(jdbc,new AgentBusinessAccess(jdbc));


    Path root=Path.of("").toAbsolutePath();while(!Files.exists(root.resolve("backend/framework/domain")))root=root.getParent();
    Path ddl=root.resolve("backend/framework/domain/src/main/resources/migration/3.7.2/ddl");
    table(jdbc,ddl.resolve("V3.7.2_44__test_asset_agent_delegation_core.sql"),"test_asset_version");
    table(jdbc,ddl.resolve("V3.7.2_21__agent_temp_attachment_idempotency.sql"),"agent_idempotency_record");
    try(var connection=ds.getConnection()){
      org.springframework.jdbc.datasource.init.ScriptUtils.executeSqlScript(connection,new org.springframework.core.io.FileSystemResource(ddl.resolve("V3.7.2_101__agent_operation_idempotency.sql")));
    }
    jdbc.execute("ALTER TABLE agent_idempotency_record ADD COLUMN identity_version VARCHAR(32) NOT NULL DEFAULT 'legacy-ci-v1',MODIFY COLUMN request_id VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL");
    var factory=new org.mybatis.spring.SqlSessionFactoryBean();factory.setDataSource(ds);factory.setMapperLocations(new org.springframework.core.io.FileSystemResource(root.resolve("backend/services/agent-integration/src/main/java/io/metersphere/agent/mapper/TestAssetMapper.xml")));
    var actual=new org.mybatis.spring.SqlSessionTemplate(factory.getObject()).getMapper(io.metersphere.agent.mapper.TestAssetMapper.class);
    var mapper=mock(io.metersphere.agent.mapper.TestAssetMapper.class,org.mockito.AdditionalAnswers.delegatesTo(actual));
    var item=new io.metersphere.agent.dto.TestAssetCatalogItemDTO();item.setId("asset");item.setProjectId("p");item.setAssetType("DOCUMENT");item.setName("document");
    var source=new io.metersphere.agent.dto.TestAssetExecutableSnapshotDTO();source.setRawContentJson("{\"rule\":\"frozen\"}");
    doReturn(item).when(mapper).selectCatalogItem("p","DOCUMENT","asset");doReturn(source).when(mapper).selectExecutableSnapshot("p","DOCUMENT","asset");
    var versions=new TestAssetVersionService();var catalog=new TestAssetCatalogService();var business=new AgentBusinessAccess(jdbc);
    org.springframework.test.util.ReflectionTestUtils.setField(versions,"mapper",mapper);
    org.springframework.test.util.ReflectionTestUtils.setField(catalog,"mapper",mapper);org.springframework.test.util.ReflectionTestUtils.setField(catalog,"versionService",versions);org.springframework.test.util.ReflectionTestUtils.setField(catalog,"globalAssetAccess",global);org.springframework.test.util.ReflectionTestUtils.setField(catalog,"sourceBusinessAccess",business);
    var governance=new TestAssetGovernanceService();org.springframework.test.util.ReflectionTestUtils.setField(governance,"globalAccess",global);
    var json=new com.fasterxml.jackson.databind.ObjectMapper();var operations=new AgentOperationExecutor(jdbc,new org.springframework.jdbc.datasource.DataSourceTransactionManager(ds));
    var tool=new TestAssetGovernanceMcpService(governance,mock(GlobalAssetCatalogService.class),global,operations,json,mock(jakarta.validation.Validator.class));org.springframework.test.util.ReflectionTestUtils.setField(tool,"catalog",catalog);org.springframework.test.util.ReflectionTestUtils.setField(tool,"businessAccess",business);
    try(var ids=mockStatic(io.metersphere.system.uid.IDGenerator.class)){
      ids.when(io.metersphere.system.uid.IDGenerator::nextStr).thenAnswer(inv->UUID.randomUUID().toString());
      var publish=args("publish_version","publish");var published=tool.execute(publish);assertEquals(json.valueToTree(published),json.valueToTree(tool.execute(publish)));
      String version=jdbc.queryForObject("SELECT id FROM test_asset_version",String.class);String frozen=jdbc.queryForObject("SELECT content_snapshot FROM test_asset_version",String.class);
      var conflict=new HashMap<>(publish);conflict.put("projectId","p");assertThrows(Exception.class,()->tool.execute(conflict));
      var cross=new HashMap<>(publish);cross.put("projectId","outside");assertThrows(Exception.class,()->tool.execute(cross));
      org.springframework.test.util.ReflectionTestUtils.setField(tool,"writesEnabled",false);assertEquals(json.valueToTree(published),json.valueToTree(tool.execute(publish)));assertThrows(Exception.class,()->tool.execute(args("publish_version","gated")));org.springframework.test.util.ReflectionTestUtils.setField(tool,"writesEnabled",true);
      var deprecate=args("deprecate_version","deprecate");deprecate.put("versionId",version);
      jdbc.execute("CREATE TRIGGER fail_deprecate BEFORE UPDATE ON test_asset_version FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='fixture-private'");assertThrows(Exception.class,()->tool.execute(deprecate));assertEquals("PUBLISHED",jdbc.queryForObject("SELECT status FROM test_asset_version",String.class));assertEquals(1L,jdbc.queryForObject("SELECT COUNT(*) FROM agent_idempotency_record",Long.class));jdbc.execute("DROP TRIGGER fail_deprecate");
      var deprecated=tool.execute(deprecate);assertEquals(json.valueToTree(deprecated),json.valueToTree(tool.execute(deprecate)));assertEquals("DEPRECATED",jdbc.queryForObject("SELECT status FROM test_asset_version",String.class));assertEquals(frozen,versions.getFrozen(version,"p","DOCUMENT","asset").getContentSnapshot());assertEquals(2L,jdbc.queryForObject("SELECT COUNT(*) FROM agent_idempotency_record",Long.class));
      jdbc.update("DELETE FROM user_role_permission WHERE permission_id='TEST_ASSET_VERSION:MANAGE'");assertThrows(Exception.class,()->tool.execute(publish));assertThrows(Exception.class,()->tool.execute(deprecate));assertEquals(frozen,jdbc.queryForObject("SELECT content_snapshot FROM test_asset_version",String.class));
    }
  }finally{AgentTokenContext.clear();if(schema.matches("gov_version_[a-f0-9]{32}"))admin.execute("DROP DATABASE "+schema);}
 }
 private static HashMap<String,Object>args(String action,String key){return new HashMap<>(Map.of("sourceProjectId","p","action",action,"assetType","DOCUMENT","id","asset","confirm",true,"requestId",key));}
 private static void table(org.springframework.jdbc.core.JdbcTemplate jdbc,Path path,String table)throws Exception{String sql=Files.readString(path);int start=sql.indexOf("CREATE TABLE "+table);if(start<0)start=sql.indexOf("CREATE TABLE IF NOT EXISTS "+table);assertTrue(start>=0);jdbc.execute(sql.substring(start,sql.indexOf(';',start)));}
}
