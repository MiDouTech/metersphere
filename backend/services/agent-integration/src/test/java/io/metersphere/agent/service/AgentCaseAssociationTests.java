package io.metersphere.agent.service;

import io.metersphere.agent.dto.AgentTestPlanAssociateRequest;
import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.agent.tool.BuiltinAgentMcpToolConfig;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.system.domain.AgentToken;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentCaseAssociationTests {
    private final AgentBusinessAccess access=mock(AgentBusinessAccess.class);
    private final AgentTestPlanWriteService plans=mock(AgentTestPlanWriteService.class);
    private final AgentCaseReviewWriteService reviews=mock(AgentCaseReviewWriteService.class);
    private final Map<String,Object> read=Map.of("requestId","batch-1","projectId","p");
    private final Map<String,Object> args=new HashMap<>(Map.of("projectId","p","targetType","PLAN","targetId","plan",
            "caseIds",List.of("a","b","c","other")));
    private JdbcTemplate jdbc;
    private AgentCaseAssociationService service;

    @BeforeEach void setup() {
        var token=new AgentToken();
        token.setId("token");
        token.setUserId("owner");
        AgentTokenContext.set(token);
        var data=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1");
        jdbc=new JdbcTemplate(data) {
            // H2 lacks the MySQL legacy-key collation. This fixture contains binary-v2 records only.
            @Override public <T> List<T> queryForList(String sql,Class<T> type,Object... params) {
                return super.queryForList(sql.replace(" COLLATE utf8mb4_general_ci",""),type,params);
            }
        };
        jdbc.execute("""
                CREATE TABLE agent_idempotency_record(id varchar PRIMARY KEY,token_id varchar,tool_name varchar,
                request_id varchar,request_hash varchar,create_time bigint,status varchar,hash_version varchar,
                identity_version varchar,response_json varchar,completed_time bigint, UNIQUE(token_id,tool_name,request_id))
                """);
        jdbc.execute("CREATE TABLE test_plan(id varchar,project_id varchar,type varchar,update_time bigint)");
        jdbc.execute("INSERT INTO test_plan VALUES('plan','p','TEST_PLAN',4)");
        jdbc.execute("CREATE TABLE case_review(id varchar,project_id varchar,update_time bigint)");
        jdbc.execute("INSERT INTO case_review VALUES('review','p',1)");
        jdbc.execute("CREATE TABLE functional_case(id varchar,project_id varchar,deleted int,update_time bigint)");
        jdbc.execute("INSERT INTO functional_case VALUES('a','p',0,1),('b','p',0,1),('c','p',0,1),('other','q',0,1)");
        jdbc.execute("CREATE TABLE plan_functional_case_effective(id varchar,test_plan_id varchar,functional_case_id varchar)");
        jdbc.execute("INSERT INTO plan_functional_case_effective VALUES('old','plan','c')");
        jdbc.execute("CREATE TABLE case_review_functional_case(id varchar,review_id varchar,case_id varchar)");
        var operations=new AgentOperationExecutor(jdbc,new DataSourceTransactionManager(data));
        service=new AgentCaseAssociationService(jdbc,access,operations,plans,reviews,mock(AgentMcpMaintenanceService.class));
    }

    @AfterEach void clear(){AgentTokenContext.clear();}

    private void confirm() {
        args.put("revision",service.preview(args).get("revision"));
        args.put("requestId","batch-1");
        args.put("confirm",true);
    }

    private List<?> states(Map<String,Object> response) {
        return ((List<?>)response.get("items")).stream().map(i->((Map<?,?>)i).get("status")).toList();
    }

    @Test void dispatchAndPartialFailureReplay() {
        var tool=new BuiltinAgentMcpToolConfig().caseAssociationBatch(service);
        assertFalse(tool.readOnlyHint());
        assertEquals(Boolean.TRUE,ReflectionTestUtils.invokeMethod(AgentMcpStreamableService.class,"bypassesGenericIdempotency",tool.name()));
        assertEquals(Boolean.FALSE,ReflectionTestUtils.invokeMethod(AgentMcpStreamableService.class,"bypassesGenericIdempotency",tool.name()+".other"));
        doAnswer(inv->{
            String id=inv.<AgentTestPlanAssociateRequest>getArgument(0).getCaseIds().getFirst();
            jdbc.update("INSERT INTO plan_functional_case_effective VALUES(?, 'plan',?)","link-"+id,id);
            if("b".equals(id)) throw new MSException("AGENT_VALIDATION_ERROR");
            return null;
        }).when(plans).associate(any());
        confirm();
        var result=tool.execute(args);
        assertEquals(result,service.receipt(read));
        assertEquals(List.of("LINKED","REJECTED","ALREADY_LINKED","UNAVAILABLE"),states(service.receipt(read)));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM plan_functional_case_effective",Integer.class));
        assertEquals(result,service.submit(args));
        verify(plans,times(2)).associate(any());
        args.put("caseIds",List.of("a"));
        assertThrows(MSException.class,()->service.submit(args));
        jdbc.update("DELETE FROM plan_functional_case_effective WHERE functional_case_id='a'");
        var first=(Map<?,?>)((List<?>)service.receipt(read).get("items")).getFirst();
        assertEquals(List.of("link-a"),first.get("relationIds"));
        assertEquals(List.of(),first.get("currentRelationIds"));
    }

    @Test void interruptedReviewResumesAndRechecksProject() {
        args.put("targetType","REVIEW");
        args.put("targetId","review");
        args.put("caseIds",List.of("a","b"));
        args.put("reviewers",List.of("member"));
        confirm();
        doAnswer(inv->jdbc.update("INSERT INTO case_review_functional_case VALUES('ra','review','a')"))
                .doThrow(new IllegalStateException("disconnect"))
                .doAnswer(inv->jdbc.update("INSERT INTO case_review_functional_case VALUES('rb','review','b')"))
                .when(reviews).associate(any());
        assertThrows(IllegalStateException.class,()->service.submit(args));
        assertEquals(List.of("LINKED","PENDING"),states(service.receipt(read)));
        assertEquals(List.of("LINKED","LINKED"),states(service.submit(args)));
        verify(reviews,times(3)).associate(any());
        assertThrows(MSException.class,()->service.receipt(Map.of("projectId","q","requestId","batch-1")));
        when(access.project("p","CASE_REVIEW:READ",false)).thenThrow(AgentBusinessAccess.denied());
        assertThrows(MSException.class,()->service.receipt(read));
    }

    @Test void stalePreviewAndMissingConfirmationRejectBeforeMutation() {
        confirm();
        args.put("confirm",false);
        assertThrows(MSException.class,()->service.submit(args));
        args.put("confirm",true);
        jdbc.update("UPDATE functional_case SET update_time=2 WHERE id='a'");
        assertThrows(MSException.class,()->service.submit(args));
        verifyNoInteractions(plans,reviews);
    }
}
