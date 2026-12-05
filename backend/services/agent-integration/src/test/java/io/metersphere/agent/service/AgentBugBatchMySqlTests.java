package io.metersphere.agent.service;

import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.system.domain.AgentToken;
import io.metersphere.sdk.exception.MSException;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named="quality.mysql",matches="true")
class AgentBugBatchMySqlTests {
    private final String schema="mcp_fix_"+UUID.randomUUID().toString().replace("-","");
    private JdbcTemplate jdbc,admin;private AgentOperationExecutor operations;private AgentBusinessAccess access;
    private AgentToken token;
    @BeforeEach void setup() throws Exception {
        admin=new JdbcTemplate(new DriverManagerDataSource("jdbc:mysql://127.0.0.1:13326/?useSSL=false&allowPublicKeyRetrieval=true","root","quality-test-only"));
        admin.execute("CREATE DATABASE "+schema+" CHARACTER SET utf8mb4");
        var ds=new DriverManagerDataSource("jdbc:mysql://127.0.0.1:13326/"+schema+"?useSSL=false&allowPublicKeyRetrieval=true","root","quality-test-only");
        jdbc=new JdbcTemplate(ds);operations=new AgentOperationExecutor(jdbc,new DataSourceTransactionManager(ds));access=new AgentBusinessAccess(jdbc);
        try(var connection=ds.getConnection()) {
            ScriptUtils.executeSqlScript(connection,new ClassPathResource("migration/3.7.2/ddl/V3.7.2_21__agent_temp_attachment_idempotency.sql"));
            ScriptUtils.executeSqlScript(connection,new ClassPathResource("migration/3.7.2/ddl/V3.7.2_101__agent_operation_idempotency.sql"));
        }
        jdbc.execute("ALTER TABLE agent_idempotency_record ADD COLUMN identity_version VARCHAR(32) NOT NULL DEFAULT 'legacy-ci-v1',MODIFY COLUMN request_id VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL");
        jdbc.execute("CREATE TABLE effect(id VARCHAR(64) PRIMARY KEY)");
        jdbc.execute("CREATE TABLE agent_token(id VARCHAR(64),user_id VARCHAR(64),enable BOOLEAN,status VARCHAR(32),scopes TEXT,project_ids TEXT,revoked_at BIGINT,expire_time BIGINT)");
        jdbc.execute("CREATE TABLE user(id VARCHAR(64),enable BOOLEAN,deleted BOOLEAN)");
        jdbc.execute("CREATE TABLE project(id VARCHAR(64),enable BOOLEAN,deleted BOOLEAN,organization_id VARCHAR(64))");
        jdbc.execute("CREATE TABLE user_role(id VARCHAR(64),enabled BOOLEAN,type VARCHAR(32))");
        jdbc.execute("CREATE TABLE user_role_relation(user_id VARCHAR(64),role_id VARCHAR(64),source_id VARCHAR(64))");
        jdbc.execute("CREATE TABLE user_role_permission(role_id VARCHAR(64),permission_id VARCHAR(64))");
        jdbc.update("INSERT INTO agent_token VALUES ('t','u',1,'ACTIVE','REVIEW_WRITE','[\"p\"]',NULL,NULL)");
        jdbc.update("INSERT INTO user VALUES ('u',1,0)");jdbc.update("INSERT INTO project VALUES ('p',1,0,'org'),('foreign',1,0,'org')");
        jdbc.update("INSERT INTO user_role VALUES ('writer',1,'PROJECT')");jdbc.update("INSERT INTO user_role_relation VALUES ('u','writer','p')");jdbc.update("INSERT INTO user_role_permission VALUES ('writer','review:create')");
        token=new AgentToken();token.setId("t");token.setUserId("u");AgentTokenContext.set(token);
    }
    @AfterEach void cleanup(){AgentTokenContext.clear();if(admin!=null && schema.matches("mcp_fix_[a-f0-9]{32}"))admin.execute("DROP DATABASE "+schema);}
    @Test void batchReplayConflictRollbackAndPermissionRevocation() {
        jdbc.execute("CREATE TABLE bug(id VARCHAR(64) PRIMARY KEY,project_id VARCHAR(64),deleted BOOLEAN,expected_resolve_time BIGINT)");
        jdbc.update("INSERT INTO bug VALUES ('a','p',0,NULL),('b','p',0,NULL)");
        jdbc.update("INSERT INTO user_role_permission VALUES ('writer','PROJECT_BUG:READ+UPDATE')");
        var projects=org.mockito.Mockito.mock(AgentProjectService.class);
        org.mockito.Mockito.when(projects.resolveProjectId("p")).thenReturn("p");
        var service=new AgentGenericMcpWriteService(operations,access,projects,jdbc);
        var items=List.of(Map.<String,Object>of("projectId","p","bugId","a","expectedResolveTime",1796659200000L),Map.<String,Object>of("projectId","p","bugId","b","expectedResolveTime",1796659200000L));
        var args=Map.<String,Object>of("requestId","batch-test","updates",items);
        var fail=new java.util.concurrent.atomic.AtomicBoolean(true);
        java.util.function.Function<Map<String,Object>,Map<String,Object>> write=item->{
            jdbc.update("UPDATE bug SET expected_resolve_time=? WHERE id=?",item.get("expectedResolveTime"),item.get("bugId"));
            jdbc.update("INSERT INTO effect VALUES (?)",item.get("bugId"));
            if(item.get("bugId").equals("b") && fail.get())throw new MSException("VERSION_CONFLICT");
            return Map.of("saved",true);
        };
        var first=service.executeBugBatch(args,write);
        assertEquals("PARTIAL_OR_FAILED",first.get("status"));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM effect",Integer.class));
        assertNull(jdbc.queryForObject("SELECT expected_resolve_time FROM bug WHERE id='b'",Long.class));
        fail.set(false);assertEquals("SUCCEEDED",service.executeBugBatch(args,write).get("status"));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM effect",Integer.class));
        assertEquals("SUCCEEDED",service.executeBugBatch(args,write).get("status"));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM effect",Integer.class));
        assertThrows(MSException.class,()->service.executeBugBatch(Map.of("requestId","batch-test","updates",List.of(items.getFirst())),write));
        jdbc.update("DELETE FROM user_role_permission WHERE permission_id='PROJECT_BUG:READ+UPDATE'");
        assertThrows(MSException.class,()->service.executeBugBatch(args,write));
    }
}
