package io.metersphere.agent.service;

import io.metersphere.agent.tool.BuiltinAgentMcpToolConfig;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.system.domain.AgentToken;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentOrganizationMemberTests {
    private JdbcTemplate jdbc;
    private AgentOrganizationMemberService service;
    private final AgentToken token=new AgentToken();
    private final AgentProjectService projects=mock(AgentProjectService.class);
    private final Map<String,Object> args=new HashMap<>(Map.of("organizationId","o","name","李明"));

    @BeforeEach void setup() {
        jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()
                +";MODE=MySQL;NON_KEYWORDS=USER,ROLE;DB_CLOSE_DELAY=-1"));
        jdbc.execute("CREATE TABLE organization(id varchar)");
        jdbc.execute("CREATE TABLE project(id varchar,organization_id varchar,enable int,deleted int)");
        jdbc.execute("CREATE TABLE user(id varchar,name varchar_ignorecase,enable int,deleted int)");
        jdbc.execute("CREATE TABLE user_role(id varchar,type varchar,enabled int)");
        jdbc.execute("CREATE TABLE user_role_relation(user_id varchar,source_id varchar,role_id varchar)");
        jdbc.execute("CREATE TABLE user_role_permission(role_id varchar,permission_id varchar)");
        jdbc.execute("INSERT INTO organization VALUES('o'),('other')");
        jdbc.execute("INSERT INTO project VALUES('p','o',1,0),('foreign','other',1,0)");
        jdbc.execute("INSERT INTO user_role VALUES('r','ORGANIZATION',1),('old','ORGANIZATION',0)");
        jdbc.execute("INSERT INTO user_role_permission VALUES('r','ORGANIZATION_PROJECT:READ')");
        jdbc.execute("""
                INSERT INTO user VALUES('actor','Alex',1,0),('a','李明',1,0),('b','李明',1,0),('c','李明明',1,0),
                ('disabled','李明',0,0),('deleted','李明',1,1),('outside','李明',1,0),('past','李明',1,0),
                ('13812345678','林',1,0),('u@example.invalid','林',1,0)
                """);
        jdbc.execute("""
                INSERT INTO user_role_relation VALUES('actor','o','r'),('a','o','r'),('a','o','r'),('b','o','r'),
                ('c','o','r'),('disabled','o','r'),('deleted','o','r'),('outside','other','r'),('past','o','old'),
                ('13812345678','o','r'),('u@example.invalid','o','r')
                """);
        token.setUserId("actor");
        var access=spy(new AgentBusinessAccess(jdbc));
        doReturn(token).when(access).activeToken(any(String[].class));
        service=new AgentOrganizationMemberService(jdbc,access,projects);
    }

    @Test void nativeLookupDoesNotGuessOrDiscloseContacts() {
        var tool=new BuiltinAgentMcpToolConfig().organizationMemberLookup(service);
        assertTrue(tool.readOnlyHint());
        var result=(Map<?,?>)tool.execute(args);
        assertEquals("AMBIGUOUS",result.get("status"));
        assertEquals(List.of("a","b"),result.get("candidateUserIds"));
        assertFalse(result.containsKey("userId"));
        args.put("selectedUserId","b");
        assertEquals(Map.of("status","SELECTED","userId","b"),service.lookup(args));
        jdbc.update("UPDATE user SET enable=0 WHERE id='b'");
        assertThrows(MSException.class,()->service.lookup(args));
        args.remove("selectedUserId");
        assertEquals("a",service.lookup(args).get("userId"));
        args.put("name","林");
        assertEquals("RESTRICTED",service.lookup(args).get("status"));
        assertEquals(List.of(),service.lookup(args).get("candidateUserIds"));
    }

    @Test void strictMatchingAndCurrentPermission() {
        for(String value:List.of("李","%","alex","_")) {
            args.put("name",value);
            assertEquals("NO_MATCH",service.lookup(args).get("status"));
        }
        args.put("name","Alex");
        assertEquals("UNIQUE",service.lookup(args).get("status"));
        args.put("organizationId","other");
        assertThrows(MSException.class,()->service.lookup(args));
        args.put("organizationId","o");
        jdbc.update("DELETE FROM user_role_permission");
        assertThrows(MSException.class,()->service.lookup(args));
    }

    @Test void restrictedTokenRequiresSameOrganizationAnchor() {
        token.setProjectIds("invalid");
        assertThrows(MSException.class,()->service.lookup(args));
        token.setProjectIds("[\"p\",\"foreign\"]");
        assertThrows(MSException.class,()->service.lookup(args));
        args.put("sourceProjectId","not-allowed");
        assertThrows(MSException.class,()->service.lookup(args));
        args.put("sourceProjectId","foreign");
        when(projects.resolveProjectId("foreign","ID")).thenReturn("foreign");
        assertThrows(MSException.class,()->service.lookup(args));
        args.put("sourceProjectId","p");
        when(projects.resolveProjectId("p","ID")).thenReturn("p");
        assertEquals("AMBIGUOUS",service.lookup(args).get("status"));
    }
}
