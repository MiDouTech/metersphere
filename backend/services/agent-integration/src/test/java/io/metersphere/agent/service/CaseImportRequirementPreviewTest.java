package io.metersphere.agent.service;

import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.support.ExcelTypeEnum;
import io.metersphere.agent.service.CaseImportRequirementPreview.*;
import io.metersphere.functional.excel.util.FunctionalCaseWorkbookSheets;
import io.metersphere.functional.request.FunctionalCaseImportRequest;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.sdk.util.JSON;
import java.io.ByteArrayOutputStream;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockMultipartFile;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CaseImportRequirementPreviewTest {
    private final GlobalAssetAccess global=mock(GlobalAssetAccess.class);
    private final AgentBusinessAccess access=mock(AgentBusinessAccess.class);
    private final JdbcTemplate jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1"));
    private final CaseImportRequirementPreview preview=new CaseImportRequirementPreview(global,jdbc,access);
    private final Declaration one=new Declaration(1,2,1,"asset","v1",3,"");

    @BeforeEach void setup() throws Exception {
        jdbc.execute(Files.readString(Path.of("../../framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_192__case_import_data_requirement.sql")));
        jdbc.execute("CREATE TABLE data_asset AS SELECT 'asset' id,'org' organization_id,0 deleted,'v1' current_version_id");
        jdbc.execute("CREATE TABLE data_asset_version AS SELECT 'v1' id,'asset' asset_id,'READY' parse_status");
        jdbc.execute("CREATE TABLE data_asset_source_quarantine(asset_id VARCHAR,restored INT)");
        jdbc.execute("CREATE TABLE functional_import_item AS SELECT 1 AS position,'job' job_id,'SUCCESS' state,'case' target_id");
        jdbc.execute("CREATE TABLE functional_case AS SELECT 'case' id,'p' project_id,0 deleted,10 update_time");
        jdbc.execute("CREATE TABLE project AS SELECT 'p' id,'org' organization_id,1 enable,0 deleted");
        when(global.authorize("p","TEST_DATA_ASSET:READ")).thenReturn(new GlobalAssetAccess.Scope("org","user"));
        when(access.userHasPermission("user","p","FUNCTIONAL_CASE:READ+UPDATE")).thenReturn(true);
    }

    private MockMultipartFile workbook(ExcelTypeEnum type,boolean includeRequirements) {
        var out=new ByteArrayOutputStream();
        try(var writer=EasyExcel.write(out).excelType(type).build()) {
            int index=0;
            if(includeRequirements)writer.write(List.of(
                List.of("用例名称","数据版本ID","用例序号","数量","数据集ID","用例别名"),
                List.of("同名","v1","1","3","asset",""),
                List.of("同名","","2","4","asset",""),
                List.of("同名","v1","3","5","asset","别名")
            ),EasyExcel.writerSheet(index++,"测试数据需求").build());
            writer.write(List.of(List.of("用例名称","用例ID","所属模块","前置条件","步骤描述","预期结果","备注","执行人","标签")),
                EasyExcel.writerSheet(index++,"测试用例").build());
            writer.write(List.of(List.of("能力编号")),EasyExcel.writerSheet(index++,"能力").build());
            writer.write(List.of(List.of("知识编号")),EasyExcel.writerSheet(index,"知识").build());
        }
        return new MockMultipartFile("file","cases."+type.name().toLowerCase(Locale.ROOT),"application/octet-stream",out.toByteArray());
    }

    @Test void namedSheetCannotBecomeACaseEvenWithNameColumn() throws Exception {
        for(var type:List.of(ExcelTypeEnum.XLS,ExcelTypeEnum.XLSX)) {
            var file=workbook(type,true);
            var selection=FunctionalCaseWorkbookSheets.inspect(file,Long.MAX_VALUE);
            assertEquals(List.of(1),selection.cases());
            assertEquals(List.of(0),selection.requirements());
            var rows=CaseImportRequirementPreview.parse(file,selection.requirements(),Long.MAX_VALUE);
            assertEquals(one,rows.getFirst());
            assertTrue(rows.get(1).issue().contains("版本"));
            assertTrue(rows.get(2).issue().contains("别名"));
            assertEquals(List.of(0),FunctionalCaseWorkbookSheets.select(workbook(type,false),Long.MAX_VALUE));
        }
    }

    private Map<String,Object> job() {
        String request=preview.freeze("{\"projectId\":\"p\"}","p","user",List.of(one),Set.of(1));
        assertEquals("p",JSON.parseObject(request,FunctionalCaseImportRequest.class).getProjectId());
        return Map.of("id","job","project_id","p","user_id","user","request_json",request,
            "state","COMPLETED","expires_at",System.currentTimeMillis()+10000);
    }

    @Test void duplicateAndUnknownDeclarationsNeverBind() {
        assertEquals("{}",preview.freeze("{}","p","user",List.of(),Set.of()));
        var rows=CaseImportRequirementPreview.read(preview.freeze("{}","p","user",List.of(one,one),Set.of(1)));
        assertTrue(rows.stream().allMatch(row -> row.issue().contains("重复")));
        when(global.authorize("p","TEST_DATA_ASSET:READ")).thenThrow(AgentBusinessAccess.denied());
        var denied=CaseImportRequirementPreview.read(preview.freeze("{}","p","user",List.of(one),Set.of(1)));
        assertTrue(denied.getFirst().issue().contains("权限"));
    }

    @Test void explicitAndIdempotentBindingToActualImportedCase() {
        var j=job();
        assertTrue(preview.display(j,"user").getFirst().selectable());
        assertFalse(preview.display(j,"user").getFirst().bound());
        assertThrows(MSException.class,()->preview.bind(j,"user",new Choice(1,2,"case",10,false)));
        assertThrows(MSException.class,()->preview.bind(j,"user",new Choice(1,2,"other",10,true)));
        assertThrows(MSException.class,()->preview.bind(j,"user",new Choice(1,2,"case",11,true)));
        var choice=new Choice(1,2,"case",10,true);
        preview.bind(j,"user",choice);
        preview.bind(j,"user",choice);
        assertTrue(preview.display(j,"user").getFirst().bound());
        assertEquals(3,jdbc.queryForObject("SELECT quantity FROM functional_case_data_requirement WHERE case_id='case'",Integer.class));
    }

    @Test void revalidateBeforeCommitAndBinding() {
        var j=job();
        var choice=new Choice(1,2,"case",10,true);
        preview.verify(j.get("request_json"),"p","user");
        when(access.userHasPermission("user","p","FUNCTIONAL_CASE:READ+UPDATE")).thenReturn(false);
        assertThrows(MSException.class,()->preview.bind(j,"user",choice));
        when(access.userHasPermission("user","p","FUNCTIONAL_CASE:READ+UPDATE")).thenReturn(true);
        jdbc.update("UPDATE data_asset SET current_version_id='v2'");
        assertThrows(MSException.class,()->preview.verify(j.get("request_json"),"p","user"));
        assertThrows(MSException.class,()->preview.bind(j,"user",choice));
        assertFalse(preview.display(j,"user").getFirst().selectable());
    }
}
