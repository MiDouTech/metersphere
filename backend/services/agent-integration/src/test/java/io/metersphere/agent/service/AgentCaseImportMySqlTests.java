package io.metersphere.agent.service;

import io.metersphere.functional.excel.domain.FunctionalCaseExcelData;
import io.metersphere.functional.request.FunctionalCaseImportRequest;
import io.metersphere.functional.service.*;
import io.metersphere.sdk.util.JSON;
import io.metersphere.system.dto.user.UserDTO;
import io.metersphere.system.service.UserLoginService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfSystemProperty(named="quality.mysql",matches="true")
class AgentCaseImportMySqlTests {
    private final String schema="case_import_"+UUID.randomUUID().toString().replace("-","");
    private JdbcTemplate admin,jdbc;
    private TransactionTemplate tx;
    private AgentCaseImportService service;
    private FunctionalCaseService cases;
    @BeforeEach void setup() throws Exception {
        int port=Integer.parseInt(System.getenv().getOrDefault("MS_QUALITY_TEST_PORT","13326"));
        String password=System.getenv().getOrDefault("MS_QUALITY_TEST_PASSWORD","quality-test-only");
        String server="jdbc:mysql://127.0.0.1:"+port+"/",options="?useSSL=false&allowPublicKeyRetrieval=true";
        admin=new JdbcTemplate(new DriverManagerDataSource(server+options,"root",password));admin.execute("CREATE DATABASE "+schema+" CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci");
        var source=new DriverManagerDataSource(server+schema+options,"root",password);jdbc=new JdbcTemplate(source);
        var manager=new DataSourceTransactionManager(source);tx=new TransactionTemplate(manager);
        try(var connection=source.getConnection()) {
            for(String migration:List.of("112__functional_import_job", "123__functional_import_followup", "130__asset_import_followup_adapter", "135__import_commit_stage", "138__plan_review_followup_v2"))
                ScriptUtils.executeSqlScript(connection,new ClassPathResource("migration/3.7.2/ddl/V3.7.2_"+migration+".sql"));
        }
        jdbc.execute("CREATE TABLE project(id VARCHAR(50),deleted BOOLEAN,enable BOOLEAN,organization_id VARCHAR(50))");jdbc.update("INSERT INTO project VALUES ('project',0,1,'org')");
        jdbc.execute("CREATE TABLE project_version(id VARCHAR(50),project_id VARCHAR(50))");jdbc.update("INSERT INTO project_version VALUES ('version','project')");
        jdbc.execute("CREATE TABLE import_business_write(name VARCHAR(100))");
        service=new AgentCaseImportService();cases=mock(FunctionalCaseService.class);
        var access=mock(AgentBusinessAccess.class);when(access.userHasPermission(anyString(),anyString(),anyString())).thenReturn(true);
        var files=mock(FunctionalCaseFileService.class);when(files.getCustomFields("project")).thenReturn(List.of());
        var modules=mock(FunctionalCaseModuleService.class);when(modules.getTree("project")).thenReturn(List.of());
        var users=mock(UserLoginService.class);var user=new UserDTO();user.setId("user");when(users.getUserDTO("user")).thenReturn(user);
        ReflectionTestUtils.setField(service,"jdbc",jdbc);ReflectionTestUtils.setField(service,"access",access);ReflectionTestUtils.setField(service,"transactionManager",manager);
        ReflectionTestUtils.setField(service,"files",files);ReflectionTestUtils.setField(service,"cases",cases);ReflectionTestUtils.setField(service,"modules",modules);ReflectionTestUtils.setField(service,"users",users);
        when(cases.getNextOrder("project")).thenReturn(1000L);
        doAnswer(call->{List<FunctionalCaseExcelData> rows=call.getArgument(0);jdbc.update("INSERT INTO import_business_write VALUES (?)",rows.getFirst().getName());return null;}).when(cases).saveImportData(anyList(),any(),anyList(),anyMap(),anyMap(),any(),any());
    }
    @Test void templateThroughPrecheckCommitAndActualRelationshipPage() throws Exception {
        jdbc.execute("ALTER TABLE functional_import_job ADD COLUMN identity_version VARCHAR(32) DEFAULT 'legacy-ci-v1'");
        jdbc.execute("CREATE TABLE user(id VARCHAR(50) PRIMARY KEY,name VARCHAR(50))");
        jdbc.update("INSERT INTO user VALUES ('user','tester')");
        jdbc.execute("ALTER TABLE project_version ADD COLUMN name VARCHAR(50)");
        jdbc.execute("CREATE TABLE functional_case(id VARCHAR(50) PRIMARY KEY,project_id VARCHAR(50),name VARCHAR(255),num BIGINT,update_time BIGINT,latest BOOLEAN,deleted BOOLEAN DEFAULT 0,version_id VARCHAR(50),create_user VARCHAR(50),workspace_id VARCHAR(50),module_id VARCHAR(50),template_id VARCHAR(50),review_status VARCHAR(50),tags VARCHAR(255),case_edit_type VARCHAR(50),pos BIGINT,ref_id VARCHAR(50),last_execute_result VARCHAR(50),update_user VARCHAR(50),create_time BIGINT,execute_user VARCHAR(50))");
        jdbc.execute("CREATE TABLE functional_case_blob(id VARCHAR(50) PRIMARY KEY,steps LONGBLOB,text_description LONGBLOB,expected_result LONGBLOB,prerequisite LONGBLOB,description LONGBLOB)");
        jdbc.execute("CREATE TABLE functional_case_relationship_edge(id VARCHAR(50) PRIMARY KEY,source_id VARCHAR(50),target_id VARCHAR(50),graph_id VARCHAR(50),create_user VARCHAR(50),create_time BIGINT,update_time BIGINT)");
        var factory=new org.mybatis.spring.SqlSessionFactoryBean();
        factory.setDataSource(jdbc.getDataSource());
        factory.setMapperLocations(new ClassPathResource("io/metersphere/functional/mapper/FunctionalCaseMapper.xml"),
                new ClassPathResource("io/metersphere/functional/mapper/FunctionalCaseBlobMapper.xml"),
                new ClassPathResource("io/metersphere/functional/mapper/FunctionalCaseRelationshipEdgeMapper.xml"),
                new ClassPathResource("io/metersphere/functional/mapper/ExtFunctionalCaseRelationshipEdgeMapper.xml"));
        var template=new org.mybatis.spring.SqlSessionTemplate(Objects.requireNonNull(factory.getObject()));
        var edges=new FunctionalCaseRelationshipEdgeService();
        ReflectionTestUtils.setField(edges,"jdbc",jdbc);
        ReflectionTestUtils.setField(edges,"functionalCaseRelationshipEdgeMapper",template.getMapper(io.metersphere.functional.mapper.FunctionalCaseRelationshipEdgeMapper.class));
        ReflectionTestUtils.setField(edges,"extFunctionalCaseRelationshipEdgeMapper",template.getMapper(io.metersphere.functional.mapper.ExtFunctionalCaseRelationshipEdgeMapper.class));
        var access=(AgentBusinessAccess)ReflectionTestUtils.getField(service,"access");
        ReflectionTestUtils.setField(service,"setupImport",new CaseSetupImport(jdbc,access,edges));
        var request=new FunctionalCaseImportRequest();request.setProjectId("project");request.setVersionId("version");
        var modules=(FunctionalCaseModuleService)ReflectionTestUtils.getField(service,"modules");
        var original=ReflectionTestUtils.getField(io.metersphere.system.dto.excel.FunctionalCaseExcelValidateHelper.class,"excelValidateHelper");
        var sequence=new java.util.concurrent.atomic.AtomicLong(11000);
        var locale=org.springframework.context.i18n.LocaleContextHolder.getLocaleContext();
        try(var factoryValidator=jakarta.validation.Validation.buildDefaultValidatorFactory();
            var beans=mockStatic(io.metersphere.sdk.util.CommonBeanFactory.class);
            var translations=mockStatic(io.metersphere.sdk.util.Translator.class);
            var generator=mockStatic(io.metersphere.system.uid.IDGenerator.class)) {
            org.springframework.context.i18n.LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
            generator.when(io.metersphere.system.uid.IDGenerator::nextStr).thenAnswer(i->String.valueOf(sequence.incrementAndGet()));
            var helper=new io.metersphere.system.dto.excel.FunctionalCaseExcelValidateHelper();
            ReflectionTestUtils.setField(helper,"validator",factoryValidator.getValidator());helper.initialize();
            beans.when(()->io.metersphere.sdk.util.CommonBeanFactory.getBean(FunctionalCaseModuleService.class)).thenReturn(modules);
            beans.when(()->io.metersphere.sdk.util.CommonBeanFactory.getBean(FunctionalCaseService.class)).thenReturn(cases);
            translations.when(()->io.metersphere.sdk.util.Translator.get(anyString())).thenAnswer(i->i.getArgument(0));
            var application=mock(io.metersphere.project.service.ProjectApplicationService.class);
            beans.when(()->io.metersphere.sdk.util.CommonBeanFactory.getBean(io.metersphere.project.service.ProjectApplicationService.class)).thenReturn(application);
            var files=spy(new FunctionalCaseFileService());
            doReturn(List.of()).when(files).getCustomFields("project");
            var out=new java.io.ByteArrayOutputStream();
            ReflectionTestUtils.invokeMethod(files,"writeExcelTemplate","project",out,true);
            var emptySetup=new org.springframework.mock.web.MockMultipartFile("file","empty-setup.xlsx","application/octet-stream",out.toByteArray());
            var unchanged=service.precheck(request,emptySetup,"empty-setup","user","WEB");
            assertEquals(4L,unchanged.get("total"));
            assertFalse(unchanged.containsKey("setup"));
            byte[] bytes;
            try(var excel=new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(out.toByteArray()))) {
                assertEquals(2,excel.getNumberOfSheets());
                var business=excel.getSheetAt(0);
                assertEquals("前置用例",business.getRow(0).getCell(9).getStringCellValue());
                for(int i=1;i<=2;i++)business.getRow(i).createCell(9).setCellValue("PRE001");
                var setup=excel.getSheet("前置用例").createRow(1);
                setup.createCell(0).setCellValue("PRE001");setup.createCell(1).setCellValue("共享指引");
                setup.createCell(4).setCellValue("准备两笔数据");setup.createCell(5).setCellValue("状态可核验");
                out.reset();excel.write(out);bytes=out.toByteArray();
            }
            var file=new org.springframework.mock.web.MockMultipartFile("file","sample.xlsx","application/octet-stream",bytes);
            var result=service.precheck(request,file,"template-roundtrip","user","WEB");
            assertEquals(4L,result.get("total"));
            assertEquals(Map.of("guides",1,"links",2,"existing",0,"linked",0),result.get("setup"));
            String job=(String)result.get("jobId");
            long now=System.currentTimeMillis();
            jdbc.update("INSERT INTO functional_import_followup(job_id,project_id,user_id,policy,request_json,group_id,state,create_time,update_time,source_kind) VALUES (?,'project','user','IMPORT_ONLY','{}','NONE','SKIPPED',?,?,'FILE')",job,now,now);
            var writer=spy(new FunctionalCaseService());
            doReturn(1000L).when(writer).getNextOrder("project");
            doAnswer(call->sequence.incrementAndGet()).when(writer).getNextNum("project");
            var templates=mock(io.metersphere.project.service.ProjectTemplateService.class);
            var defaults=new io.metersphere.system.dto.sdk.TemplateDTO();defaults.setId("default");
            when(templates.getDefaultTemplateDTO(eq("project"),anyString())).thenReturn(defaults);
            var projects=mock(io.metersphere.project.mapper.ProjectMapper.class);
            var project=new io.metersphere.project.domain.Project();project.setOrganizationId("org");
            when(projects.selectByPrimaryKey("project")).thenReturn(project);
            when(modules.createCaseModule(anyList(),eq("project"),anyList(),any(),anyMap(),any())).thenAnswer(i->{
                List<String> paths=i.getArgument(0);
                return Map.of(paths.getFirst(),paths.getFirst().equals("/AI 造数指引")?"setup":"regular");
            });
            ReflectionTestUtils.setField(writer,"projectMapper",projects);
            ReflectionTestUtils.setField(writer,"projectTemplateService",templates);
            ReflectionTestUtils.setField(writer,"functionalCaseModuleService",modules);
            ReflectionTestUtils.setField(writer,"functionalCaseMapper",template.getMapper(io.metersphere.functional.mapper.FunctionalCaseMapper.class));
            ReflectionTestUtils.setField(writer,"functionalCaseBlobMapper",template.getMapper(io.metersphere.functional.mapper.FunctionalCaseBlobMapper.class));
            ReflectionTestUtils.setField(writer,"operationLogService",mock(io.metersphere.system.log.service.OperationLogService.class));
            ReflectionTestUtils.setField(writer,"importEffectOutbox",mock(FunctionalImportEffectOutbox.class));
            ReflectionTestUtils.setField(service,"cases",writer);
            service.action(job,"commit","user","WEB");
            service.drain();
            var receipt=service.get(job,"user","WEB",1,10);
            assertEquals("COMPLETED",receipt.get("state"),receipt.toString());
            assertEquals(5,jdbc.queryForObject("SELECT COUNT(*) FROM functional_case",Integer.class));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(DISTINCT target_id) FROM functional_case_relationship_edge",Integer.class));
            var saved=jdbc.queryForObject("SELECT b.steps FROM functional_case_blob b JOIN functional_case c ON b.id=c.id WHERE c.module_id='setup'",byte[].class);
            var step=new com.fasterxml.jackson.databind.ObjectMapper().readTree(saved).get(0);
            assertEquals("准备两笔数据",step.get("desc").asText());
            assertEquals("状态可核验",step.get("result").asText());
            assertEquals(Map.of("guides",1,"links",2,"existing",0,"linked",2),receipt.get("setup"));
            var page=new io.metersphere.functional.request.RelationshipRequest();
            page.setType("PRE");page.setProjectId("project");
            page.setId(jdbc.queryForObject("SELECT target_id FROM functional_import_item WHERE position=1 AND job_id=?",String.class,job));
            var linked=edges.getFunctionalCasePage(page);
            assertEquals(1,linked.size());assertEquals("共享指引",linked.getFirst().getName());
            var cancel=new io.metersphere.functional.request.RelationshipDeleteRequest();
            cancel.setId(linked.getFirst().getId());cancel.setCaseId(linked.getFirst().getCaseId());cancel.setType("PRE");
            tx.executeWithoutResult(status->edges.delete(cancel));
            assertTrue(edges.getFunctionalCasePage(page).isEmpty());
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM functional_case_relationship_edge",Integer.class));
        } finally {
            ReflectionTestUtils.setField(io.metersphere.system.dto.excel.FunctionalCaseExcelValidateHelper.class,"excelValidateHelper",original);
            org.springframework.context.i18n.LocaleContextHolder.setLocaleContext(locale);
        }
    }

    @Test void sharedGuideAndEdgesRollbackTogether() {
        job("linked",2);
        jdbc.execute("CREATE TABLE functional_case(id VARCHAR(50) PRIMARY KEY,project_id VARCHAR(50),num BIGINT,update_time BIGINT,latest BOOLEAN,deleted BOOLEAN)");
        jdbc.execute("CREATE TABLE functional_case_relationship_edge(source_id VARCHAR(50),target_id VARCHAR(50),PRIMARY KEY(source_id,target_id))");
        jdbc.update("INSERT INTO functional_case VALUES ('old','project',12001,100,1,0),('other','foreign',12002,100,1,0)");
        var access=(AgentBusinessAccess)ReflectionTestUtils.getField(service,"access");
        var edges=mock(FunctionalCaseRelationshipEdgeService.class);
        var setups=new CaseSetupImport(jdbc,access,edges);
        ReflectionTestUtils.setField(service,"setupImport",setups);
        var guide=new CaseSetupImport.Guide("PRE1",2,"guide","/AI 造数指引","condition","prepare","check","notes");
        var item=new FunctionalCaseExcelData();
        String request=jdbc.queryForObject("SELECT request_json FROM functional_import_job WHERE id='linked'",String.class);
        item.setSetupReferences("ID:12002");
        assertThrows(io.metersphere.sdk.exception.MSException.class,()->setups.freeze(request,"project","user",List.of(),List.of(item)));
        item.setSetupReferences("PRE1,ID:12001");
        jdbc.update("UPDATE functional_import_job SET request_json=?",setups.freeze(request,"project","user",List.of(guide),List.of(item,item)));
        for(int i=1;i<=2;i++) {
            item.setName("case"+i);
            jdbc.update("UPDATE functional_import_item SET payload=? WHERE position=?",JSON.toJSONString(item),i);
        }
        doAnswer(call->{
            List<FunctionalCaseExcelData> rows=call.getArgument(0);
            var row=rows.getFirst();row.setImportedCaseId(row.getName());
            jdbc.update("INSERT INTO functional_case VALUES (?,'project',42,101,1,0)",row.getName());
            return null;
        }).when(cases).saveImportData(anyList(),any(),anyList(),anyMap(),anyMap(),any(),any());
        var inject=new java.util.concurrent.atomic.AtomicBoolean(true);
        doAnswer(call->{
            io.metersphere.functional.request.RelationshipAddRequest r=call.getArgument(0);
            assertEquals("PRE",r.getType());
            List<String> ids=call.getArgument(1);
            for(String target:ids) jdbc.update("INSERT INTO functional_case_relationship_edge VALUES (?,?)",r.getId(),target);
            if(inject.getAndSet(false)) throw new IllegalStateException("injected");
            return null;
        }).when(edges).add(any(),anyList(),eq("user"));
        service.action("linked","commit","user","WEB");
        service.drain();
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM functional_case WHERE id IN ('case1','guide')",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM functional_case_relationship_edge",Integer.class));
        service.drain();
        service.action("linked","retry","user","WEB");
        service.drain();
        var receipt=service.get("linked","user","WEB",1,10);
        assertEquals("COMPLETED",receipt.get("state"));
        assertEquals(2L,receipt.get("total"));
        assertEquals(Map.of("guides",1,"links",4,"linked",4,"existing",2),receipt.get("setup"));
        assertEquals(4,jdbc.queryForObject("SELECT COUNT(*) FROM functional_case_relationship_edge",Integer.class));
        var definitions=spy(new FunctionalCaseService());
        ReflectionTestUtils.setField(definitions,"caseLifecycleJdbc",jdbc);
        var detail=new io.metersphere.functional.dto.FunctionalCaseDetailDTO();
        doReturn(Map.of("old",detail,"guide",detail)).when(definitions).getAgentCaseDetails(anyList(),eq("project"),eq(true));
        assertEquals(2,definitions.getAgentSetupCases("project","case1").size());
        jdbc.update("INSERT INTO functional_case_relationship_edge VALUES ('old','case1')");
        assertThrows(io.metersphere.sdk.exception.MSException.class,()->definitions.getAgentSetupCases("project","case1"));
        jdbc.update("UPDATE functional_case_relationship_edge SET target_id='other' WHERE source_id='old'");
        assertThrows(io.metersphere.sdk.exception.MSException.class,()->definitions.getAgentSetupCases("project","case1"));
    }

    @AfterEach void cleanup(){if(admin!=null&&schema.matches("case_import_[a-f0-9]{32}"))admin.execute("DROP DATABASE "+schema);}
    private void job(String id,int count){
        var request=new FunctionalCaseImportRequest();request.setProjectId("project");request.setVersionId("version");long now=System.currentTimeMillis();
        jdbc.update("INSERT INTO functional_import_job(id,project_id,user_id,token_id,request_id,request_hash,request_json,template_hash,source_hash,source_name,source_bytes,create_time,update_time,expires_at) VALUES (?,'project','user','WEB',?,'hash',?,?,'source','cases.xlsx',?,?,?,?)",id,id,JSON.toJSONString(request),org.apache.commons.codec.digest.DigestUtils.sha256Hex("[]"),new byte[]{1},now,now,now+86400000);
        jdbc.update("INSERT INTO functional_import_followup(job_id,project_id,user_id,policy,request_json,group_id,state,create_time,update_time,source_kind) VALUES (?,'project','user','IMPORT_ONLY','{}','NONE','SKIPPED',?,?,'FILE')",id,now,now);
        for(int i=1;i<=count;i++){var item=new FunctionalCaseExcelData();item.setName("case"+i);jdbc.update("INSERT INTO functional_import_item(job_id,position,action,payload,state) VALUES (?,?,'CREATE',?,'PENDING')",id,i,JSON.toJSONString(item));}
    }
    @Test void failedItemDiagnosticsNeverLogSensitiveExceptionMessageOrStack() {
        job("diagnostic-job",1);service.action("diagnostic-job","commit","user","WEB");
        String sentinel="SECRET_IMPORT_BODY_TOKEN_94721";
        doThrow(new IllegalStateException(sentinel,new java.sql.SQLException(sentinel,"42000",1064)))
            .when(cases).saveImportData(anyList(),any(),anyList(),anyMap(),anyMap(),any(),any());
        var logger=(ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        var capture=new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        capture.start();logger.addAppender(capture);
        try {
            service.drain();
            assertTrue(capture.list.stream().anyMatch(e->e.getFormattedMessage().contains("IMPORT_ITEM_WRITE") && e.getFormattedMessage().contains("diagnostic-job")));
            assertTrue(capture.list.stream().noneMatch(e->e.getFormattedMessage().contains(sentinel)));
            assertTrue(capture.list.stream().noneMatch(e->e.getThrowableProxy()!=null));
            assertEquals("FAILED",jdbc.queryForObject("SELECT state FROM functional_import_item WHERE job_id='diagnostic-job'",String.class));
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM import_business_write",Integer.class));
        } finally {logger.detachAppender(capture);capture.stop();}
    }
    @Test void stopResumeAndReplayNeverDuplicateCommittedItems(){
        job("job",2);service.action("job","commit","user","WEB");
        tx.execute(status->service.processOne("job"));
        service.action("job","stop","user","WEB");assertNull(tx.execute(status->service.processOne("job")));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM import_business_write",Integer.class));
        service.action("job","retry","user","WEB");service.drain();service.drain();
        assertEquals("COMPLETED",service.get("job","user","WEB",1,10).get("state"));
        service.action("job","commit","user","WEB");service.drain();
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM import_business_write",Integer.class));
    }
    @Test void workerUsesFrozenTemplateLanguageAndRestoresThreadLanguage(){
        job("localized",1);
        jdbc.update("UPDATE functional_import_job SET request_json=JSON_SET(request_json,'$.importLocale','zh-CN') WHERE id='localized'");
        var previous=org.springframework.context.i18n.LocaleContextHolder.getLocaleContext();
        org.springframework.context.i18n.LocaleContextHolder.setLocale(java.util.Locale.ENGLISH);
        try {
            doAnswer(call->{
                assertEquals(java.util.Locale.SIMPLIFIED_CHINESE,org.springframework.context.i18n.LocaleContextHolder.getLocale());
                jdbc.update("INSERT INTO import_business_write VALUES ('localized')");return null;
            }).when(cases).saveImportData(anyList(),any(),anyList(),anyMap(),anyMap(),any(),any());
            service.action("localized","commit","user","WEB");
            tx.execute(status->service.processOne("localized"));
            assertEquals(java.util.Locale.ENGLISH,org.springframework.context.i18n.LocaleContextHolder.getLocale());
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM import_business_write",Integer.class));
        } finally {org.springframework.context.i18n.LocaleContextHolder.setLocaleContext(previous);}
    }
    @Test void itemAndBusinessWriteRollBackTogetherAndRetryUsesFrozenData(){
        job("job",1);service.action("job","commit","user","WEB");
        tx.executeWithoutResult(status->{service.processOne("job");status.setRollbackOnly();});
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM import_business_write",Integer.class));
        assertEquals("PENDING",jdbc.queryForObject("SELECT state FROM functional_import_item",String.class));
        service.drain();assertEquals("case1",jdbc.queryForObject("SELECT name FROM import_business_write",String.class));
        assertEquals("COMPLETED",service.get("job","user","WEB",1,10).get("state"));
    }
}
