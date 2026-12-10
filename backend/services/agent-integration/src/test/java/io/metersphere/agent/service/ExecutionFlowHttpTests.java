package io.metersphere.agent.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import io.metersphere.agent.controller.*;
import java.nio.file.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.mock.web.MockServletContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

/** Real MVC, DI/proxies, transactions and SQL. Authentication adapter alone uses a test identity. */
class ExecutionFlowHttpTests {
  AnnotationConfigWebApplicationContext context;MockMvc mvc;
  @Configuration @EnableWebMvc @EnableTransactionManagement
  @Import({ExecutionFlowController.class,BusinessGovernanceExceptionHandler.class,ExecutionFlowRepository.class,ExecutionPlanService.class,ExecutionActivityService.class,ExecutionAdviceService.class,ExecutionFlowMetricsService.class})
  static class App {
    @Bean DataSource dataSource(){return new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");}
    @Bean PlatformTransactionManager transactionManager(DataSource ds){return new DataSourceTransactionManager(ds);}
    @Bean JdbcTemplate jdbcTemplate(DataSource ds) throws Exception {var j=new JdbcTemplate(ds);j.execute("CREATE TABLE project(id VARCHAR(64) PRIMARY KEY)");j.update("INSERT INTO project VALUES('p')");j.execute("CREATE TABLE external_executor_session(id VARCHAR(64) PRIMARY KEY,project_id VARCHAR(64))");j.update("INSERT INTO external_executor_session VALUES('s','p')");j.execute("CREATE TABLE agent_run_lifecycle(session_id VARCHAR(64) PRIMARY KEY,phase VARCHAR(24),scope_json LONGTEXT)");j.update("INSERT INTO agent_run_lifecycle VALUES('s','EXECUTING','[\"a\"]')");j.execute("CREATE TABLE external_executor_event(id VARCHAR(64),session_id VARCHAR(64))");j.update("INSERT INTO external_executor_event VALUES('event','s')");j.execute("CREATE TABLE external_executor_evidence(id VARCHAR(64),session_id VARCHAR(64))");j.execute("CREATE TABLE ai_execution_reuse_progress(project_id VARCHAR(64),source_type VARCHAR(32),source_id VARCHAR(64),state_json LONGTEXT)");for(String sql:Files.readString(Path.of("../../framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_175__execution_flow_guidance.sql")).split(";"))if(!sql.isBlank())j.execute(sql);return j;}
    @Bean ExternalExecutorService external(){var service=mock(ExternalExecutorService.class);doAnswer(i->{if(!"p".equals(i.getArgument(0))||!"s".equals(i.getArgument(1)))throw AgentBusinessAccess.denied();return null;}).when(service).requireSession(anyString(),anyString(),anyBoolean());return service;}
    @Bean AgentExecutionReuseAccess access(){var access=mock(AgentExecutionReuseAccess.class);when(access.authorize(anyString(),anyBoolean(),anyString(),anyString())).thenReturn("test-user");return access;}
  }
  @BeforeEach void start(){context=new AnnotationConfigWebApplicationContext();context.setServletContext(new MockServletContext());context.register(App.class);context.addBeanFactoryPostProcessor(factory->((org.springframework.beans.factory.support.BeanDefinitionRegistry)factory).removeBeanDefinition(org.springframework.context.annotation.AnnotationConfigUtils.COMMON_ANNOTATION_PROCESSOR_BEAN_NAME));context.refresh();mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(new io.metersphere.system.security.RequestTraceFilter()).build();}
  @AfterEach void stop(){context.close();}
  String json(Object body) throws Exception{return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(body);}
  Map<String,Object> plan(){return Map.of("projectId","p","sessionId","s","requestId","web-plan","expectedRevision",0,"seal",true,"items",List.of(Map.of("itemKey","a","state","PENDING","steps",List.of(Map.of("stepKey","one","required",true,"state","PENDING","expectedHash","a".repeat(64))),"dependencies",List.of())));}
  @Test void mvcPlanMetricsPolicyAndSafeErrorsWorkThroughTransactionalBeans() throws Exception {
    mvc.perform(post("/api/ai/execution-flow/plans").contentType("application/json").content(json(plan()))).andExpect(status().isOk()).andExpect(jsonPath("$.sealed").value(true));
    mvc.perform(get("/api/ai/execution-flow/s/metrics").param("projectId","p")).andExpect(status().isOk()).andExpect(jsonPath("$.available").value(true)).andExpect(jsonPath("$.pending").value(1));
    mvc.perform(get("/api/ai/execution-flow/policy").param("projectId","p")).andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("OBSERVE"));
    mvc.perform(get("/api/ai/execution-flow/s/plan").param("projectId","other-project")).andExpect(status().isForbidden()).andExpect(jsonPath("$.traceId").exists());
  }
  @Test void databaseFaultRollsBackPlanAndNeverLeaksRawSql() throws Exception {
    var jdbc=context.getBean(JdbcTemplate.class);jdbc.execute("DROP TABLE agent_execution_flow_item");var response=mvc.perform(post("/api/ai/execution-flow/plans").contentType("application/json").content(json(plan()))).andReturn().getResponse();assertEquals(503,response.getStatus());assertFalse(response.getContentAsString().contains("INSERT INTO"));assertFalse(response.getContentAsString().contains("JdbcSQL"));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM agent_execution_flow_plan",Integer.class));
  }
  @Test void permissionAndUnexpectedFailuresKeepFilterResponseAndLogTraceTogether() throws Exception {var flow=(ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger(ExecutionFlowDiagnostics.class);var http=(ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger(BusinessGovernanceExceptionHandler.class);var sink=new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();sink.start();flow.addAppender(sink);http.addAppender(sink);try{for(boolean unexpected:List.of(false,true)){sink.list.clear();String trace=unexpected?"flow-unexpected-trace":"NONE";var body=new LinkedHashMap<>(plan());if(unexpected)doThrow(new IllegalStateException("PRIVATE_CREDENTIAL")).when(context.getBean(ExternalExecutorService.class)).requireSession(anyString(),anyString(),anyBoolean());else body.put("projectId","outside");mvc.perform(post("/api/ai/execution-flow/plans").header("X-Request-ID",trace).contentType("application/json").content(json(body))).andExpect(status().is(unexpected?500:403)).andExpect(header().string("X-Request-ID",trace)).andExpect(jsonPath("$.traceId").value(trace)).andExpect(jsonPath("$.code").value(unexpected?"BUSINESS_ASSET_INTERNAL_ERROR":"RESOURCE_NOT_ACCESSIBLE"));assertTrue(sink.list.size()>=3);for(var event:sink.list){assertTrue(event.getFormattedMessage().contains("traceId="+trace));assertFalse(event.getFormattedMessage().contains("PRIVATE_CREDENTIAL"));}assertNull(org.slf4j.MDC.get("traceId"));}}finally{flow.detachAppender(sink);http.detachAppender(sink);sink.stop();}}
}
