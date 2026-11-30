package io.metersphere.agent.service;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.system.domain.AgentToken;
class TestAssetNativeVersionAuthorizationTests {
 @Test void scopeFreeTokenPublishesAndDeprecatesWithCurrentSourcePermissionsAndFrozenSnapshot(){
    var jdbc=new org.springframework.jdbc.core.JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(
      "jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=USER;DB_CLOSE_DELAY=-1","sa",""));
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

    var mapper=mock(io.metersphere.agent.mapper.TestAssetMapper.class);
    var versions=new TestAssetVersionService();var catalog=new TestAssetCatalogService();
    org.springframework.test.util.ReflectionTestUtils.setField(versions,"mapper",mapper);
    org.springframework.test.util.ReflectionTestUtils.setField(catalog,"mapper",mapper);
    org.springframework.test.util.ReflectionTestUtils.setField(catalog,"versionService",versions);
    org.springframework.test.util.ReflectionTestUtils.setField(catalog,"globalAssetAccess",global);
    org.springframework.test.util.ReflectionTestUtils.setField(catalog,"sourceBusinessAccess",new AgentBusinessAccess(jdbc));
    var item=new io.metersphere.agent.dto.TestAssetCatalogItemDTO();item.setId("asset");item.setProjectId("p");item.setAssetType("DOCUMENT");item.setName("document");
    var executable=new io.metersphere.agent.dto.TestAssetExecutableSnapshotDTO();executable.setRawContentJson("{\"rule\":\"frozen\"}");
    when(mapper.selectCatalogItem("p","DOCUMENT","asset")).thenReturn(item);
    when(mapper.selectExecutableSnapshot("p","DOCUMENT","asset")).thenReturn(executable);
    var stored=new java.util.concurrent.atomic.AtomicReference<io.metersphere.agent.dto.TestAssetVersionDTO>();
    doAnswer(inv->{stored.set(inv.getArgument(0));return null;}).when(mapper).insertVersion(any());
    when(mapper.selectVersionById(anyString())).thenAnswer(inv->stored.get());
    when(mapper.deprecateVersion(anyString(),eq("p"),eq("DOCUMENT"),eq("asset"))).thenReturn(1);
    try(var ids=mockStatic(io.metersphere.system.uid.IDGenerator.class)){
      ids.when(io.metersphere.system.uid.IDGenerator::nextStr).thenReturn("version");
      assertEquals(item,catalog.sourcePublishAsset("p","p","DOCUMENT","asset"));
      String snapshot=stored.get().getContentSnapshot();assertTrue(snapshot.contains("frozen"));assertEquals("actor",stored.get().getPublishedBy());
      assertEquals("DEPRECATED",catalog.sourceDeprecateVersion("p","p","version","DOCUMENT","asset").getStatus());
      assertEquals(snapshot,versions.getFrozen("version","p","DOCUMENT","asset").getContentSnapshot());
      assertThrows(Exception.class,()->catalog.sourcePublishAsset("p","outside","DOCUMENT","asset"));
      jdbc.update("DELETE FROM user_role_permission WHERE permission_id='TEST_ASSET_VERSION:MANAGE'");
      assertThrows(Exception.class,()->catalog.sourcePublishAsset("p","p","DOCUMENT","asset"));
      jdbc.update("INSERT INTO user_role_permission VALUES('writer','TEST_ASSET_VERSION:MANAGE')");jdbc.update("DELETE FROM user_role_permission WHERE permission_id='FUNCTIONAL_CASE_AI:READ'");
      assertThrows(Exception.class,()->catalog.sourceDeprecateVersion("p","p","version","DOCUMENT","asset"));
      assertEquals(snapshot,stored.get().getContentSnapshot());
    }finally{AgentTokenContext.clear();}
 }
}
