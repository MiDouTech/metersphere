package io.metersphere.agent.service;

import com.alibaba.excel.EasyExcel;
import io.metersphere.agent.dto.AgentCaseDTO;
import io.metersphere.agent.mapper.AgentCaseSchemaMapper;
import io.metersphere.functional.dto.FunctionalCaseDetailDTO;
import io.metersphere.functional.excel.domain.FunctionalCaseExcelData;
import io.metersphere.functional.excel.util.FunctionalCaseWorkbookSheets;
import io.metersphere.functional.service.FunctionalCaseService;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.sdk.util.JSON;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import java.io.ByteArrayOutputStream;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CaseSetupImportTests {
    private MockMultipartFile excel(boolean duplicate) {
        var output = new ByteArrayOutputStream();
        try (var writer=EasyExcel.write(output).build()) {
            var guide=List.of("PRE001","准备数据","AI 造数指引/会员","当前品牌","创建会员","会员可用","每轮独立");
            var rows=new ArrayList<List<String>>();
            rows.add(List.of("前置编号","用例名称","所属模块","适用条件","步骤描述","预期结果","备注"));
            rows.add(guide);
            if(duplicate) rows.add(guide);
            writer.write(rows,EasyExcel.writerSheet(0,"前置用例").build());
            writer.write(List.of(List.of("用例名称","前置用例"),List.of("业务","PRE001")),EasyExcel.writerSheet(1,"测试用例").build());
            writer.write(List.of(List.of("用例名称")),EasyExcel.writerSheet(2,"测试数据需求").build());
        }
        return new MockMultipartFile("file","cases.xlsx","application/octet-stream",output.toByteArray());
    }

    @Test void workbookOrderAndIdentityAreIndependentOfBusinessPositions() throws Exception {
        var file=excel(false);
        var selected=FunctionalCaseWorkbookSheets.inspect(file,Long.MAX_VALUE);
        assertEquals(List.of(1),selected.cases());
        assertEquals(List.of(0),selected.guides());
        assertEquals(List.of(2),selected.requirements());
        assertThrows(MSException.class,()->FunctionalCaseWorkbookSheets.select(file,Long.MAX_VALUE));
        var defs=CaseSetupImport.parse(file,selected.guides(),Long.MAX_VALUE);
        assertEquals("/AI 造数指引/会员",defs.getFirst().module());
        assertThrows(MSException.class,()->CaseSetupImport.parse(excel(true),selected.guides(),Long.MAX_VALUE));
        var access=mock(AgentBusinessAccess.class);
        var service=new CaseSetupImport(null,access,null);
        var row=new FunctionalCaseExcelData();
        row.setSetupReferences("PRE001，PRE001\nPRE001");
        assertEquals(List.of("PRE001"),CaseSetupImport.references(row));
        assertThrows(MSException.class,()->service.freeze("{}","p","u",defs,List.of(row)));
        when(access.userHasPermission(eq("u"),eq("p"),anyString())).thenReturn(true);
        String frozen=service.freeze("{\"projectId\":\"p\",\"dataRequirements\":[]}","p","u",defs,List.of(row,row));
        assertEquals(Map.of("links",2,"guides",1,"existing",0,"linked",0),CaseSetupImport.summary(frozen));
        assertTrue(frozen.contains("dataRequirements"));
        assertThrows(MSException.class,()->service.freeze("{}","p","u",defs,List.of()));
        row.setSetupReferences("PRE002");
        assertThrows(MSException.class,()->service.freeze("{}","p","u",defs,List.of(row)));
        row.setSetupReferences("ID:-1");
        assertThrows(MSException.class,()->CaseSetupImport.references(row));
    }

    @Test void projectionExcludesExecutionFactsAndChangesTheFingerprint() {
        var svc=mock(FunctionalCaseService.class);
        var source=new AgentCaseDTO();source.setProjectId("p");source.setCaseId("business");
        var baseline=AgentDirectExecutionService.definition(source);
        assertFalse(baseline.containsKey("setupCases"));
        var guide=new FunctionalCaseDetailDTO();guide.setProjectId("p");guide.setId("setup");
        guide.setCaseEditType("STEP");
        guide.setSteps("[{\"desc\":\"准备\",\"result\":\"已准备\",\"actualResult\":\"PRIVATE_OUTCOME\"}]");
        when(svc.getAgentSetupCases("p","business")).thenReturn(List.of(guide));
        CaseSetupContext.attach(source,svc,new AgentCaseSchemaMapper());
        var result=AgentDirectExecutionService.definition(source);
        assertNotEquals(baseline,result);
        var content=JSON.toJSONString(result.get("setupCases"));
        assertTrue(content.contains("已准备"));assertFalse(content.contains("PRIVATE_OUTCOME"));
        guide.setDescription("修订内容");
        CaseSetupContext.attach(source,svc,new AgentCaseSchemaMapper());
        assertNotEquals(result,AgentDirectExecutionService.definition(source));
        var response=new LinkedHashMap<String,Object>();
        CaseSetupContext.instructions(response,source);
        assertTrue(response.get("instructions").toString().contains("BLOCKED"));
    }
}
