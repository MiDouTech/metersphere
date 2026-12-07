package io.metersphere.agent.service;

import static org.mockito.Mockito.*;

import com.sun.net.httpserver.HttpServer;
import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.system.domain.AgentToken;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * Loopback-only browser integration fixture. Real controllers/services/DB; fixture IAM, no
 * deployment.
 */
@EnabledIfSystemProperty(named = "run.browser.fixture", matches = "true")
class AgentRunBrowserFixtureTests {
  @Test
  void serveRealLifecycleForBrowser() throws Exception {
    var test = new AgentRunRequirementAcceptanceTests();
    test.prepare();
    var jdbc = test.fixture.jdbc;
    jdbc.execute(
        "CREATE TABLE ai_execution_task(id varchar(64),project_id varchar(64),name varchar(255))");
    jdbc.execute(
        "CREATE TABLE ai_execution_attempt(id varchar(64),task_id varchar(64),status"
            + " varchar(24),start_time bigint,finish_time bigint,executor_id varchar(64))");
    jdbc.update("INSERT INTO ai_execution_task VALUES('history-task','p','历史托管任务')");
    jdbc.update(
        "INSERT INTO ai_execution_attempt"
            + " VALUES('old-attempt','history-task','FAILED',1000,2000,'executor'),('new-attempt','history-task','SUCCESS',3000,4000,'executor')");
    jdbc.execute(
        "CREATE TABLE ai_execution_step_result(execution_id varchar(64),step_id varchar(64),attempt"
            + " int,status varchar(24),input_snapshot longtext,output_summary"
            + " longtext,assertion_result longtext,error_code varchar(64),artifact_ids"
            + " longtext,started_at bigint,finished_at bigint,create_time bigint)");
    jdbc.update(
        "INSERT INTO ai_execution_step_result"
            + " VALUES('old-attempt','old-check',1,'FAILED','{}','旧轮次失败事实','{}','CHECK_FAILED','[]',1000,2000,1000),('new-attempt','new-check',1,'SUCCESS','{}','新轮次通过事实','{}',NULL,'[]',3000,4000,3000)");
    Path root = Path.of("").toAbsolutePath();
    while (!Files.exists(root.resolve("frontend"))) root = root.getParent();
    for (String sql :
        Files.readString(
                root.resolve(
                    "backend/framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_170__business_reuse_records.sql"))
            .split(";")) if (!sql.isBlank()) jdbc.execute(sql);
    var global = (GlobalAssetAccess) ReflectionTestUtils.getField(test.runs, "global");
    var access = (AgentBusinessAccess) ReflectionTestUtils.getField(test.runs, "access");
    var fault = new AtomicInteger();
    doAnswer(
            invocation -> {
              if (fault.get() == 403) throw AgentBusinessAccess.denied();
              if (fault.get() == 500)
                throw new org.springframework.dao.DataAccessResourceFailureException(
                    "SELECT private_fixture FROM unavailable_fixture");
              return new GlobalAssetAccess.Scope("org", "actor");
            })
        .when(global)
        .context("p");
    var records =
        new BusinessReuseRecordService(
            jdbc,
            global,
            access,
            new io.metersphere.agent.security.AgentFactCipher(),
            test.fixture.service,
            mock(EvidenceCatalogService.class));
    ReflectionTestUtils.setField(test.runs, "records", records);
    test.change(
        "UPDATE",
        "materials",
        Map.of(
            "phase",
            "PREPARING",
            "materials",
            List.of(Map.of("id", "approved-requirement", "version", "1.0", "title", "批准需求文档"))));
    String original = test.id;
    var retest = test.runs.start("p", "executor", "second", "云店二十项回归", original);
    test.id = (String) retest.get("sessionId");
    var scope = java.util.stream.IntStream.rangeClosed(1, 20).mapToObj(i -> "检查点" + i).toList();
    test.execute(scope);
    var results =
        java.util.stream.IntStream.range(0, 20)
            .mapToObj(i -> test.result(scope.get(i), i < 18 ? "PASS" : "FAIL"))
            .toList();
    test.change(
        "FINISH",
        "twenty-finished",
        Map.of("outcome", "FAILED", "results", results, "retention", "隔离测试数据保留，未操作线上"));
    test.change("KNOWLEDGE", "no-change", Map.of("state", "NO_CHANGE", "reason", "业务规则没有变化"));
    var calls = new CopyOnWriteArrayList<Map<String, Object>>();
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 18347), 0);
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
            String path = exchange.getRequestURI().getPath();
            byte[] output;
            int status;
            if (path.equals("/fixture/fault")) {
              String query = Objects.toString(exchange.getRequestURI().getQuery(), "status=0");
              fault.set(Integer.parseInt(query.replace("status=", "")));
              output = "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
              status = 200;
            } else {
              var request =
                  MockMvcRequestBuilders.request(
                          HttpMethod.valueOf(exchange.getRequestMethod()), exchange.getRequestURI())
                      .accept(MediaType.APPLICATION_JSON);
              byte[] body = exchange.getRequestBody().readAllBytes();
              if (body.length > 0) request.contentType(MediaType.APPLICATION_JSON).content(body);
              var response = test.http.perform(request).andReturn().getResponse();
              output = response.getContentAsByteArray();
              status = response.getStatus();
            }
            calls.add(
                Map.of(
                    "method",
                    exchange.getRequestMethod(),
                    "path",
                    exchange.getRequestURI().toString(),
                    "status",
                    status));
            exchange.getResponseHeaders().set("Content-Type", "application/json;charset=UTF-8");
            exchange.sendResponseHeaders(status, output.length);
            exchange.getResponseBody().write(output);
          } catch (Exception failure) {
            exchange.sendResponseHeaders(500, -1);
          } finally {
            exchange.close();
            AgentTokenContext.clear();
          }
        });
    Path evidence = root.resolve("docs/implementation/test-agent-lifecycle-20261207");
    Path stop = evidence.resolve("browser-fixture-stop");
    try {
      server.start();
      Files.writeString(
          evidence.resolve("browser-fixture-ready.json"),
          test.json.writeValueAsString(
              Map.of("port", 18347, "original", original, "failedRun", test.id)));
      long end = System.currentTimeMillis() + 900000;
      while (!Files.exists(stop) && System.currentTimeMillis() < end) Thread.sleep(200);
      Files.writeString(
          evidence.resolve("browser-http-evidence.json"),
          test.json.writerWithDefaultPrettyPrinter().writeValueAsString(calls));
    } finally {
      server.stop(0);
      workers.shutdownNow();
      test.cleanup();
    }
  }
}
