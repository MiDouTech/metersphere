package io.metersphere.agent.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.metersphere.agent.constants.AgentTokenScope;
import io.metersphere.agent.security.*;
import io.metersphere.agent.tool.*;
import io.metersphere.system.domain.AgentToken;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;

class BusinessAssetMcpTests {
  @AfterEach
  void clear() {
    AgentTokenContext.clear();
  }

  @Test
  void discoveryAndCallUseResourceOwnedKeysWithoutInventingGenericRequestId() {
    var executor = mock(ExternalExecutorService.class);
    when(executor.connect("p", "executor", "stable")).thenReturn(Map.of("sessionId", "session"));
    var handler = new BuiltinAgentMcpToolConfig().externalExecutorConnectTool(executor);
    var registry = new AgentMcpToolRegistry(List.of(handler));
    var transport = new AgentMcpStreamableService();
        org.springframework.test.util.ReflectionTestUtils.setField(transport, "runtimeRoleAccess", org.mockito.Mockito.mock(io.metersphere.agent.service.AgentRuntimeRoleAccess.class));
    var cache = mock(AgentIdempotencyService.class);
    var limiter = mock(AgentTokenRateLimiter.class);
    when(limiter.tryAcquireTool(anyString(), anyString())).thenReturn(true);
    ReflectionTestUtils.setField(transport, "agentMcpToolRegistry", registry);
    ReflectionTestUtils.setField(transport, "safeErrorMapper", new AgentSafeErrorMapper());
    ReflectionTestUtils.setField(transport, "agentTokenRateLimiter", limiter);
    ReflectionTestUtils.setField(transport, "agentIdempotencyService", cache);
    var token = new AgentToken();
    token.setId("token");
    token.setScopes(AgentTokenScope.BUSINESS_ASSET_WRITE);
    AgentTokenContext.set(token);
    Map<?, ?> schema =
        ReflectionTestUtils.invokeMethod(transport, "schemaWithIdempotency", handler);
    assertFalse(((Map<?, ?>) schema.get("properties")).containsKey("requestId"));
    var request =
        Map.<String, Object>of(
            "jsonrpc",
            "2.0",
            "id",
            1,
            "method",
            "tools/call",
            "params",
            Map.of(
                "name",
                handler.name(),
                "arguments",
                Map.of("projectId", "p", "executorId", "executor", "requestKey", "stable")));
    assertTrue(transport.handle(request).containsKey("result"));
    verify(executor).connect("p", "executor", "stable");
    verifyNoInteractions(cache);
    assertThrows(
        BusinessGovernanceException.class,
        () -> handler.execute(Map.of("projectId", "p", "executorId", 42, "requestKey", "stable")));
  }

  @Test
  void legacyScopesAreMetadataAndCurrentRolesRemainTheAuthorizationBoundary() {
    // Since 2026-11-23, historical scopes neither reject a new feature nor grant a user role.
    assertTrue(AgentTokenScopeParser.hasScope(Set.of(), AgentTokenScope.BUSINESS_ASSET_WRITE));
    assertTrue(AgentTokenScopeParser.hasScope(Set.of("AGENT_ALL"), AgentTokenScope.SHARED_CONFIGURATION_RESOLVE));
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
    var token=new AgentToken();token.setId("token");token.setUserId("actor");token.setScopes("");AgentTokenContext.set(token);
    var global=new GlobalAssetAccess(jdbc,new AgentBusinessAccess(jdbc));
    assertThrows(io.metersphere.sdk.exception.MSException.class,()->global.authorize("p","BUSINESS_ASSET:WRITE"));
    jdbc.update("INSERT INTO user_role_relation VALUES('actor','writer','org')");
    jdbc.update("INSERT INTO user_role_permission VALUES('writer','BUSINESS_ASSET:WRITE')");
    assertEquals("actor",global.authorize("p","BUSINESS_ASSET:WRITE").actorId(),"valid scope-free Token uses freshly granted current role");
    assertThrows(io.metersphere.sdk.exception.MSException.class,()->global.authorize("outside","BUSINESS_ASSET:WRITE"),"role does not bypass Token whitelist");
    assertThrows(io.metersphere.sdk.exception.MSException.class,()->global.authorize("p","SHARED_CONFIGURATION:RESOLVE"),"business role does not acquire configuration access");
    token.setScopes("AGENT_ALL");jdbc.update("UPDATE agent_token SET scopes='AGENT_ALL'");
    jdbc.update("DELETE FROM user_role_permission");
    assertThrows(io.metersphere.sdk.exception.MSException.class,()->global.authorize("p","BUSINESS_ASSET:WRITE"),"legacy wildcard cannot restore revoked role");
    jdbc.update("INSERT INTO user_role_permission VALUES('writer','BUSINESS_ASSET:WRITE')");jdbc.update("UPDATE agent_token SET enable=FALSE");
    assertThrows(io.metersphere.sdk.exception.MSException.class,()->global.authorize("p","BUSINESS_ASSET:WRITE"),"current role cannot revive disabled Token");
  }
}
