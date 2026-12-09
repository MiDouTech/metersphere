package io.metersphere.agent.service;

import static org.mockito.Mockito.*;

import com.sun.net.httpserver.HttpServer;
import io.metersphere.agent.controller.*;
import io.metersphere.agent.security.*;
import io.metersphere.system.domain.AgentToken;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.http.*;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * Real lifecycle/record controllers, services and database. IAM and empty inventory are fixtures.
 */
@EnabledIfSystemProperty(named = "run.closure.browser", matches = "true")
class AgentRunClosureBrowserFixtureTests {
  @Test
  void serve() throws Exception {
    var test = new AgentRunRequirementAcceptanceTests();
    test.prepare();
    var jdbc = test.fixture.jdbc;
    jdbc.execute(
        "CREATE TABLE ai_execution_task(id varchar(64),project_id varchar(64),name varchar(255))");
    jdbc.execute(
        "CREATE TABLE ai_execution_attempt(id varchar(64),task_id varchar(64),status"
            + " varchar(24),start_time bigint,finish_time bigint,executor_id varchar(64))");
    jdbc.execute(
        "CREATE TABLE ai_execution_step_result(execution_id varchar(64),step_id varchar(64),attempt"
            + " int,status varchar(24))");
    jdbc.execute(
        "CREATE TABLE functional_case(id varchar(64),project_id varchar(64),name"
            + " varchar(255),deleted int)");
    jdbc.execute(
        "CREATE TABLE agent_case_submission(id varchar(64),project_id varchar(64),case_id"
            + " varchar(64),result varchar(24),create_time bigint,gate_status varchar(24),user_id"
            + " varchar(64))");
    var global = (GlobalAssetAccess) ReflectionTestUtils.getField(test.runs, "global");
    var access = (AgentBusinessAccess) ReflectionTestUtils.getField(test.runs, "access");
    when(global.authorize(eq("p"), anyString()))
        .thenReturn(new GlobalAssetAccess.Scope("org", "actor"));
    when(access.userHasPermission(eq("actor"), eq("p"), anyString())).thenReturn(true);
    jdbc.execute("CREATE TABLE organization(id varchar(64) PRIMARY KEY)");
    jdbc.update("INSERT INTO organization VALUES('org')");
    Path root = Path.of("").toAbsolutePath();
    while (!Files.exists(root.resolve("frontend"))) root = root.getParent();
    for (String sql :
        Files.readString(
                root.resolve(
                    "backend/framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_170__business_reuse_records.sql"))
            .split(";")) if (!sql.isBlank()) jdbc.execute(sql);
    var cipher = new AgentFactCipher();
    ReflectionTestUtils.setField(
        cipher, "encodedKey", Base64.getEncoder().encodeToString(new byte[32]));
    var records =
        BusinessAssetTransactionProxy.wrap(
            new BusinessReuseRecordService(
                jdbc,
                global,
                access,
                cipher,
                test.fixture.service,
                mock(EvidenceCatalogService.class)),
            jdbc);
    ReflectionTestUtils.setField(test.runs, "records", records);
    String historical = test.id;
    test.change(
        "FINISH",
        "historical-end",
        Map.of(
            "outcome", "CANCELED", "reason", "旧任务取消", "retention", "未操作数据", "results", List.of()));
    jdbc.update("DELETE FROM agent_run_knowledge_job WHERE session_id=?", historical);
    jdbc.update(
        "UPDATE agent_run_lifecycle SET knowledge_json=NULL WHERE session_id=?", historical);
    test.id =
        (String)
            test.runs
                .start("p", "executor", "closure-second", "真实接口集成回归：独立执行事实与业务知识关联分离，长标题自动换行检查")
                .get("sessionId");
    test.execute(List.of("one", "two", "three"));
    test.change(
        "FINISH",
        "mixed-end",
        Map.of(
            "outcome",
            "FAILED",
            "retention",
            "隔离自测数据保留",
            "results",
            List.of(
                test.result("one", "PASS"),
                test.result("two", "FAIL"),
                Map.of(
                    "key",
                    "three",
                    "result",
                    "NOT_EXECUTED",
                    "actual",
                    "尚未执行",
                    "reason",
                    "等待测试数据"))));
    var recordRequest = new LinkedHashMap<String, Object>();
    recordRequest.put("sourceProjectId", "p");
    recordRequest.put("sourceType", "EXTERNAL_SESSION");
    recordRequest.put("sourceId", test.id);
    recordRequest.put("requestId", "browser-record");
    recordRequest.put("status", "FAIL");
    recordRequest.put("frozenStepKeys", List.of("one", "two", "three"));
    recordRequest.put(
        "steps",
        List.of(
            Map.of(
                "stepKey",
                "one",
                "result",
                "PASS",
                "expectedSnapshot",
                "通过",
                "attempt",
                1,
                "startedAt",
                1,
                "endedAt",
                2),
            Map.of(
                "stepKey",
                "two",
                "result",
                "FAIL",
                "expectedSnapshot",
                "通过",
                "attempt",
                1,
                "startedAt",
                1,
                "endedAt",
                2),
            Map.of(
                "stepKey",
                "three",
                "result",
                "BLOCKED",
                "expectedSnapshot",
                "通过",
                "attempt",
                1,
                "startedAt",
                1,
                "endedAt",
                2)));
    String record = (String) records.save(recordRequest).get("recordId");
    var inventory = mock(BusinessKnowledgeService.class);
    when(inventory.browserList("p", "", false)).thenReturn(List.of());
    var mvc =
        MockMvcBuilders.standaloneSetup(
                new AgentRunLifecycleController(test.runs),
                new BusinessReuseRecordController(records),
                new BusinessAssetController(mock(BusinessAssetService.class), inventory))
            .setControllerAdvice(
                new BusinessGovernanceExceptionHandler(),
                new io.metersphere.system.controller.handler.ResultResponseBodyAdvice())
            .build();
    var calls = new CopyOnWriteArrayList<Map<String, Object>>();
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 18357), 0);
    var workers = Executors.newFixedThreadPool(4);
    server.setExecutor(workers);
    server.createContext(
        "/",
        exchange -> {
          var token = new AgentToken();
          token.setId("token");
          token.setUserId("actor");
          AgentTokenContext.set(token);
          try {
            var request =
                MockMvcRequestBuilders.request(
                        HttpMethod.valueOf(exchange.getRequestMethod()), exchange.getRequestURI())
                    .accept(MediaType.APPLICATION_JSON);
            byte[] body = exchange.getRequestBody().readAllBytes();
            if (body.length > 0) request.contentType(MediaType.APPLICATION_JSON).content(body);
            var response = mvc.perform(request).andReturn().getResponse();
            byte[] output = response.getContentAsByteArray();
            calls.add(
                Map.of(
                    "method",
                    exchange.getRequestMethod(),
                    "path",
                    exchange.getRequestURI().getPath(),
                    "status",
                    response.getStatus()));
            exchange.getResponseHeaders().set("Content-Type", "application/json;charset=UTF-8");
            exchange.sendResponseHeaders(response.getStatus(), output.length);
            exchange.getResponseBody().write(output);
          } catch (Exception failure) {
            exchange.sendResponseHeaders(500, -1);
          } finally {
            exchange.close();
            AgentTokenContext.clear();
          }
        });
    Path evidence = root.resolve("docs/implementation/run-knowledge-closure-20261209");
    Files.createDirectories(evidence);
    try {
      server.start();
      Files.writeString(
          evidence.resolve("browser-ready.json"),
          test.json.writeValueAsString(
              Map.of("port", 18357, "historical", historical, "run", test.id, "record", record)));
      long end = System.currentTimeMillis() + 900000;
      while (!Files.exists(evidence.resolve("browser-stop")) && System.currentTimeMillis() < end)
        Thread.sleep(200);
      Files.writeString(
          evidence.resolve("browser-http.json"),
          test.json.writerWithDefaultPrettyPrinter().writeValueAsString(calls));
    } finally {
      server.stop(0);
      workers.shutdownNow();
      test.cleanup();
    }
  }
}
