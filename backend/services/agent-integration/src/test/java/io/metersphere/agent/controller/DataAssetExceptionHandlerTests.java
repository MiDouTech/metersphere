package io.metersphere.agent.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import io.metersphere.agent.service.*;
import io.metersphere.agent.tool.data.DataAssetMcpTools;
import io.metersphere.sdk.exception.MSException;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class DataAssetExceptionHandlerTests {
  @Test void serviceFailureKeepsItsDiagnosticTraceAcrossHttpAndNativeBoundaries() {
    String trace="1d112fe8-86ac-41f6-805e-c72f6adef110";
    var failure=new DataAssetFailure(new DataAssetErrors.Safe("DATA_ASSET_READ_FAILED","数据内容暂时无法读取",500),trace,new java.sql.SQLException("private-database-details","08001",1045));
    var response=new DataAssetExceptionHandler().handle(failure,new org.springframework.mock.web.MockHttpServletRequest());
    assertEquals(trace,response.getBody().getTraceId());
    assertSame(failure,assertThrows(DataAssetFailure.class,()->DataAssetErrors.nativeBoundary(()->{throw failure;})));
  }
  @Test void tabularValidationMessagesAreSafeClientErrors() {
    for(String message:List.of("字段配置无效","表头模式无效","JSON对象记录已有字段名，请选择无表头模式","JSON记录结构必须一致","空数据不能设置首行为表头","表头字段不能为空或重复","字段配置数量与数据列数不一致","字段名不能超过255字符","数据行字段数量与表头不一致","各工作表表头必须一致")) {
      var mapped=DataAssetErrors.map(new MSException(message));assertEquals(400,mapped.status(),message);assertEquals("DATA_ASSET_VALIDATION_ERROR",mapped.code());assertEquals(message,mapped.message());
    }
    assertEquals(500,DataAssetErrors.map(new MSException("private-unrecognized-schema-error")).status());
  }
  @Test void realUploadPreviewAndSchemaPutExposeValidationBoundary() throws Exception {
    var access=mock(GlobalAssetAccess.class);when(access.authorize(any(),anyString())).thenReturn(new GlobalAssetAccess.Scope("org","actor"));
    var worker=new DataAssetParseJobService(mock(org.springframework.jdbc.core.JdbcTemplate.class),access,new DataAssetParser());
    var boundary=MockMvcBuilders.standaloneSetup(new DataAssetController(service,new DataAssetParser(),mock(DataAssetBatchService.class),mock(DataAssetLegacyService.class),worker)).setControllerAdvice(new DataAssetExceptionHandler()).build();
    for(String text:List.of("a,a\n1,2","a,b\n1")) {
      var file=new org.springframework.mock.web.MockMultipartFile("file","sample.csv","text/csv",text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
      var result=boundary.perform(multipart("/test-data-assets/uploads/preview").file(file).param("headerMode","FIRST_ROW").accept(org.springframework.http.MediaType.APPLICATION_JSON)).andReturn();
      assertEquals(400,result.getResponse().getStatus());assertEquals("DATA_ASSET_VALIDATION_ERROR",body(result).get("code"));assertNotNull(body(result).get("traceId"));
    }
    when(service.save(eq("asset"),anyMap())).thenThrow(new MSException("字段配置数量与数据列数不一致"));
    var result=boundary.perform(put("/test-data-assets/asset").contentType(org.springframework.http.MediaType.APPLICATION_JSON).accept(org.springframework.http.MediaType.APPLICATION_JSON).content("{\"expectedRevision\":1,\"tabularSchema\":{\"headerMode\":\"NONE\",\"columns\":[{\"name\":\"编号\"}]}}")).andReturn();
    assertEquals(400,result.getResponse().getStatus());assertEquals("DATA_ASSET_VALIDATION_ERROR",body(result).get("code"));assertEquals("字段配置数量与数据列数不一致",body(result).get("message"));
  }
  @Test void unavailableLeaseUsesSafeConflictBoundary() {
    var response=new AgentExecutionExceptionHandler(new AgentSafeErrorMapper()).business(new MSException("TEST_DATASET_NOT_AVAILABLE"),new org.springframework.mock.web.MockHttpServletRequest());
    assertEquals(409,DataAssetErrors.map(new MSException("TEST_DATASET_NOT_AVAILABLE")).status());
    assertEquals(409,response.getStatusCode().value());assertEquals("TEST_DATASET_NOT_AVAILABLE",response.getBody().getCode());
    assertEquals("测试数据当前不可用于执行，请刷新或选择其他数据",response.getBody().getMessage());assertNotNull(response.getBody().getTraceId());
  }
  @Test void quarantinedRecordsUseSafeConflictBoundary() throws Exception {
    var records=mock(DataAssetRecordService.class);
    when(records.page(isNull(),eq("archived"),isNull(),eq(1),eq(100))).thenThrow(new MSException("系统归档不可作为测试数据消费"));
    var boundary=MockMvcBuilders.standaloneSetup(new DataAssetRecordController(records)).setControllerAdvice(new DataAssetExceptionHandler()).build();
    var result=boundary.perform(get("/test-data-assets/archived/records").accept(org.springframework.http.MediaType.APPLICATION_JSON)).andReturn();
    assertEquals(409,result.getResponse().getStatus());
    var error=body(result);assertEquals("DATA_ASSET_SOURCE_QUARANTINED",error.get("code"));
    assertEquals("系统归档不可作为测试数据消费",error.get("message"));assertNotNull(error.get("traceId"));
  }
  @Test
  void globalCatalogRejectsUnsupportedTypesBeforeLegacyDispatch() {
    var access = mock(GlobalAssetAccess.class);
    var projects = mock(AgentBusinessAccess.class);
    var legacy = mock(TestAssetCatalogService.class);
    var jdbc = mock(org.springframework.jdbc.core.JdbcTemplate.class);
    var global = new GlobalAssetCatalogService(access, projects, legacy, jdbc);
    for (String type : List.of("PRIVATE_TOKEN_TYPE", "TASK", "STEP")) {
      var error =
          assertThrows(
              MSException.class,
              () -> global.catalog(null, type, null, null, null, null, null, false, 1, 20));
      assertEquals("请选择有效的资产类型", error.getMessage());
      assertEquals(400, DataAssetErrors.map(error).status());
    }
    verifyNoInteractions(access, projects, legacy, jdbc);
  }

  DataAssetService service;
  TestAssetCatalogService legacyCatalog;
  TestAssetGovernanceService governance;
  MockMvc mvc;
  final com.fasterxml.jackson.databind.ObjectMapper json =
      new com.fasterxml.jackson.databind.ObjectMapper();

  @BeforeEach
  void setup() throws Exception {
    service = mock(DataAssetService.class);
    governance = mock(TestAssetGovernanceService.class);
    var controller =
        new DataAssetController(
            service,
            new DataAssetParser(),
            mock(DataAssetBatchService.class),
            mock(DataAssetLegacyService.class),
            mock(DataAssetParseJobService.class));
    var categories = new TestAssetController();
    legacyCatalog = mock(TestAssetCatalogService.class);
    var catalogField = TestAssetController.class.getDeclaredField("service");
    catalogField.setAccessible(true);
    catalogField.set(categories, legacyCatalog);
    var field = TestAssetController.class.getDeclaredField("governanceService");
    field.setAccessible(true);
    field.set(categories, governance);
    var publication =
        new DataAssetPublicationController(
            service,
            mock(GlobalAssetAccess.class),
            mock(AgentBusinessAccess.class),
            mock(TestAssetVersionService.class));
    mvc =
        MockMvcBuilders.standaloneSetup(
                controller,
                categories,
                publication,
                new GlobalAssetCatalogController(mock(GlobalAssetCatalogService.class)))
            .defaultRequest(get("/").accept(org.springframework.http.MediaType.APPLICATION_JSON))
            .setControllerAdvice(
                new AgentExecutionExceptionHandler(new AgentSafeErrorMapper()),
                new DataAssetExceptionHandler(),
                new io.metersphere.system.controller.handler.ResultResponseBodyAdvice())
            .build();
  }

  private Map<?, ?> body(MvcResult result) throws Exception {
    return json.readValue(
        result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8),
        Map.class);
  }

  @Test
  void legacyPublishedAndContentCodesRetainTheirExistingProtocol() throws Exception {
    when(legacyCatalog.publishAsset("project", "DOCUMENT", "asset"))
        .thenThrow(new MSException("ASSET_VERSION_NOT_FOUND"));
    var published =
        mvc.perform(
                post("/test-assets/catalog/DOCUMENT/asset/publish").param("projectId", "project"))
            .andReturn();
    assertEquals(404, published.getResponse().getStatus());
    assertEquals("ASSET_VERSION_NOT_FOUND", body(published).get("code"));
    when(legacyCatalog.detail("project", "CASE", "asset"))
        .thenThrow(
            new AgentCaseContentReader.ContentException(
                "CASE_CONTENT_FORMAT_INVALID", "/content", null));
    var content =
        mvc.perform(get("/test-assets/catalog/CASE/asset").param("projectId", "project"))
            .andReturn();
    assertEquals(400, content.getResponse().getStatus());
    assertEquals("CASE_CONTENT_FORMAT_INVALID", body(content).get("code"));
    assertEquals(
        "DATA_ASSET_INTERNAL_ERROR",
        DataAssetErrors.map(new MSException("PRIVATE_TOKEN_SECRET")).code());
  }

  @Test
  void nativeTraceMatchesSafeDiagnosticAndUnknownMessagesRemainOpaque() throws Exception {
    String secret = "PRIVATE_SQL_PASSWORD_token";
    when(service.detail("project", "asset"))
        .thenThrow(
            new org.springframework.dao.DataAccessResourceFailureException(
                secret, new java.sql.SQLException(secret, "42000", 1064)));
    var tool =
        new DataAssetMcpTools()
            .dataAssetManage(
                service,
                mock(DataAssetBatchService.class),
                mock(DataAssetParseJobService.class),
                mock(DataAssetLegacyService.class));
    var logger =
        (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(DataAssetErrors.class);
    var capture =
        new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
    capture.start();
    logger.addAppender(capture);
    try {
      var failure =
          assertThrows(
              DataAssetFailure.class,
              () ->
                  tool.execute(
                      Map.of("sourceProjectId", "project", "action", "detail", "id", "asset")));
      var dto = new AgentSafeErrorMapper().toApiError(failure, "ignored-supplied-trace");
      assertEquals(failure.traceId(), dto.getTraceId());
      assertEquals("DATA_ASSET_INTERNAL_ERROR", dto.getCode());
      assertFalse(json.writeValueAsString(dto).contains(secret));
      assertNull(failure.getCause());
      assertTrue(
          capture.list.stream()
              .anyMatch(
                  event ->
                      event.getFormattedMessage().contains(dto.getTraceId())
                          && event.getFormattedMessage().contains("42000")
                          && event.getFormattedMessage().contains("1064")));
      assertTrue(
          capture.list.stream()
              .noneMatch(
                  event ->
                      event.getFormattedMessage().contains(secret)
                          || event.getThrowableProxy() != null));
      assertEquals(
          "DATA_ASSET_INTERNAL_ERROR", DataAssetErrors.map(new MSException("FAILED")).code());
    } finally {
      logger.detachAppender(capture);
      capture.stop();
    }
  }

  @Test
  void expectedConflictPermissionNotFoundAndStorageRetainCorrectStatusAndSafeMessages()
      throws Exception {
    when(service.save(eq("asset"), anyMap())).thenThrow(new MSException("数据已更新，请刷新后重试"));
    var conflict =
        mvc.perform(
                put("/test-data-assets/asset")
                    .contentType("application/json")
                    .content("{\"expectedRevision\":1}"))
            .andReturn();
    assertEquals(409, conflict.getResponse().getStatus());
    assertEquals("DATA_ASSET_VERSION_CONFLICT", body(conflict).get("code"));
    assertEquals("数据已更新，请刷新后重试", body(conflict).get("message"));
    when(service.detail("asset")).thenThrow(AgentBusinessAccess.denied());
    var denied = mvc.perform(get("/test-data-assets/asset")).andReturn();
    assertEquals(403, denied.getResponse().getStatus());
    assertEquals("AGENT_RESOURCE_NOT_ACCESSIBLE", body(denied).get("code"));
    doThrow(new MSException("数据资产不存在或无访问权限")).when(service).detail("asset");
    assertEquals(
        404, mvc.perform(get("/test-data-assets/asset")).andReturn().getResponse().getStatus());
    doThrow(new MSException("原始文件暂时无法下载")).when(service).detail("asset");
    var storage = mvc.perform(get("/test-data-assets/asset")).andReturn();
    assertEquals(503, storage.getResponse().getStatus());
    assertEquals("DATA_ASSET_STORAGE_UNAVAILABLE", body(storage).get("code"));
  }

  @Test
  void frameworkValidationAndCategoryBusinessErrorsUseScopedAdvice() throws Exception {
    var missing = mvc.perform(delete("/test-data-assets/asset")).andReturn();
    assertEquals(400, missing.getResponse().getStatus());
    assertEquals("DATA_ASSET_VALIDATION_ERROR", body(missing).get("code"));
    var malformed =
        mvc.perform(
                post("/test-data-assets")
                    .contentType("application/json")
                    .content("{broken sensitive-token"))
            .andReturn();
    assertEquals(400, malformed.getResponse().getStatus());
    assertFalse(malformed.getResponse().getContentAsString().contains("sensitive-token"));
    doThrow(new MSException("分类包含资产或子分类，请选择迁移或转为未分类"))
        .when(governance)
        .delete(eq("category"), any());
    var category =
        mvc.perform(
                delete("/test-assets/categories/category")
                    .contentType("application/json")
                    .content("{\"strategy\":\"BLOCK\"}"))
            .andReturn();
    assertEquals(409, category.getResponse().getStatus());
    assertEquals("ASSET_CATEGORY_CONFLICT", body(category).get("code"));
    assertEquals("分类包含资产或子分类，请选择迁移或转为未分类", body(category).get("message"));
  }

  @Test
  void unknownSqlAndUnknownBusinessMessagesNeverLeakAndCarrySafeCorrelatedDiagnostics()
      throws Exception {
    String secret = "password=PRIVATE_SQL_token";
    var logger =
        (ch.qos.logback.classic.Logger)
            org.slf4j.LoggerFactory.getLogger(DataAssetExceptionHandler.class);
    var capture =
        new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
    capture.start();
    logger.addAppender(capture);
    try {
      when(service.detail("asset"))
          .thenThrow(
              new org.springframework.dao.DataAccessResourceFailureException(
                  secret, new java.sql.SQLException(secret, "08001", 1045)));
      var response =
          mvc.perform(get("/test-data-assets/asset").header("X-Trace-Id", secret)).andReturn();
      assertEquals(500, response.getResponse().getStatus());
      assertEquals("DATA_ASSET_INTERNAL_ERROR", body(response).get("code"));
      assertFalse(response.getResponse().getContentAsString().contains(secret));
      String trace = body(response).get("traceId").toString();
      assertDoesNotThrow(() -> UUID.fromString(trace));
      String log = capture.list.getFirst().getFormattedMessage();
      assertTrue(log.contains(trace));
      assertTrue(log.contains("sqlState=08001"));
      assertTrue(log.contains("1045"));
      assertFalse(log.contains(secret));
      assertNull(capture.list.getFirst().getThrowableProxy());
      doThrow(new MSException(secret)).when(service).detail("asset");
      response = mvc.perform(get("/test-data-assets/asset")).andReturn();
      assertEquals(500, response.getResponse().getStatus());
      assertFalse(response.getResponse().getContentAsString().contains(secret));
      assertFalse(
          capture.list.stream()
              .anyMatch(
                  event ->
                      event.getFormattedMessage().contains(secret)
                          || event.getThrowableProxy() != null));
    } finally {
      logger.detachAppender(capture);
      capture.stop();
    }
  }

  @Test
  void httpAndNativeShareConflictAndValidationCodes() throws Exception {
    when(service.save(eq("asset"), anyMap())).thenThrow(new MSException("数据已更新，请刷新后重试"));
    when(service.save(eq("project"), eq("asset"), anyMap()))
        .thenThrow(new MSException("数据已更新，请刷新后重试"));
    var web =
        mvc.perform(
                put("/test-data-assets/asset")
                    .contentType("application/json")
                    .content("{\"expectedRevision\":1}"))
            .andReturn();
    var tool =
        new DataAssetMcpTools()
            .dataAssetManage(
                service,
                mock(DataAssetBatchService.class),
                mock(DataAssetParseJobService.class),
                mock(DataAssetLegacyService.class));
    var nativeError =
        assertThrows(
            BusinessGovernanceException.class,
            () ->
                tool.execute(
                    Map.of(
                        "sourceProjectId",
                        "project",
                        "action",
                        "update",
                        "id",
                        "asset",
                        "data",
                        Map.of("expectedRevision", 1))));
    assertEquals(body(web).get("code"), nativeError.code());
    assertEquals(body(web).get("message"), nativeError.getMessage());
    var missing = mvc.perform(delete("/test-data-assets/asset")).andReturn();
    nativeError =
        assertThrows(
            BusinessGovernanceException.class, () -> tool.execute(Map.of("action", "list")));
    assertEquals(body(missing).get("code"), nativeError.code());
  }
}
