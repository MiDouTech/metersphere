package io.metersphere.agent.service;

import com.sun.net.httpserver.HttpServer;
import io.metersphere.agent.controller.*;
import io.metersphere.sdk.util.JSON;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.http.*;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Explicitly local development fixture: real controllers/JDBC/transactions, mocked identity and record adapter. */
@EnabledIfSystemProperty(named="knowledge.browser.fixture",matches="true")
class BusinessKnowledgeBrowserFixture extends KnowledgeMigrationServiceTests {
  @Test void serve() throws Exception {
    var cipher=new io.metersphere.agent.security.AgentFactCipher();
    var realRecords=new BusinessReuseRecordService(jdbc,global,permissions,cipher,org.mockito.Mockito.mock(ExternalExecutorService.class),org.mockito.Mockito.mock(EvidenceCatalogService.class));
    knowledge=BusinessAssetTransactionProxy.wrap(new BusinessKnowledgeService(jdbc,service,global,permissions,realRecords),jdbc);
    migration=new KnowledgeMigrationService(jdbc,global,service,knowledge,realRecords,cipher,new org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.getDataSource()));
    service.submit(request("browser-legacy",null,0,"BROWSER_LEGACY_PRIVATE_MARKER"));
    var mvc=MockMvcBuilders.standaloneSetup(new BusinessAssetController(service,knowledge),
        new BusinessKnowledgeController(knowledge,migration),new BusinessReuseRecordController(realRecords))
        .defaultRequest(MockMvcRequestBuilders.get("/").accept(MediaType.APPLICATION_JSON))
        .setControllerAdvice(new BusinessGovernanceExceptionHandler()).build();
    var server=HttpServer.create(new InetSocketAddress("127.0.0.1",18783),0);
    server.createContext("/",exchange->{
      try {
        var request=MockMvcRequestBuilders.request(HttpMethod.valueOf(exchange.getRequestMethod()),exchange.getRequestURI())
            .accept(MediaType.APPLICATION_JSON).contentType(MediaType.APPLICATION_JSON)
            .content(exchange.getRequestBody().readAllBytes());
        var response=mvc.perform(request).andReturn().getResponse();
        String payload=response.getContentAsString(StandardCharsets.UTF_8);
        if(response.getStatus()<400)payload=JSON.toJSONString(Map.of("code",100200,"data",new com.fasterxml.jackson.databind.ObjectMapper().readValue(payload,Object.class)));
        byte[] bytes=payload.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type","application/json;charset=UTF-8");
        exchange.sendResponseHeaders(response.getStatus(),bytes.length);exchange.getResponseBody().write(bytes);
      } catch(Exception failure) {
        byte[] bytes="{\"code\":\"FIXTURE_FAILURE\",\"message\":\"Local fixture request failed\"}".getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(500,bytes.length);exchange.getResponseBody().write(bytes);
      } finally {exchange.close();}
    });
    server.start();
    Path root=Path.of("").toAbsolutePath();while(!Files.exists(root.resolve("frontend")))root=root.getParent();
    Path stop=root.resolve(".build/knowledge-browser-fixture-stop");
    System.out.println("LOCAL_KNOWLEDGE_FIXTURE_READY identity=mock records=real database=real-H2 controllers=real factsKey=absent");
    try {long deadline=System.currentTimeMillis()+900000;while(!Files.exists(stop)&&System.currentTimeMillis()<deadline)Thread.sleep(100);}
    finally {server.stop(0);}
  }
}
