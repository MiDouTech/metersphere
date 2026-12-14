package io.metersphere.agent.service;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class DatasetAdmissionServiceTests {
    @Test void technicalRecordNameAndOverlongEnvironmentCannotPassAdmission() {
        var input=new java.util.LinkedHashMap<String,Object>(Map.of("name","活动查询测试数据","summary","活动查询样本","purpose","验证活动查询","usageInstructions","使用前确认对象存在","environmentRef","test-env"));
        var record=new java.util.LinkedHashMap<String,Object>(Map.of("recordKey","1","name","execution-data-uuid","sourceObjectId","1","reusePurpose","只读查询","reuseConditions","仅限测试环境","cleanupStatus","RETAINED","values",Map.of("activityId","1")));
        input.put("records",List.of(record));
        assertEquals("PENDING_CONFIRMATION",new DatasetAdmissionService().assess(input).get("admissionStatus"));
        record.put("name","活动查询样本");input.put("environmentRef","a".repeat(129));
        assertThrows(io.metersphere.sdk.exception.MSException.class,()->new DatasetAdmissionService().assess(input));
    }
    @Test void qualifiedArchiveRetainsPurposeWhenImportedAsDataAsset() {
        var definition=new java.util.LinkedHashMap<String,Object>();
        definition.put("name","活动查询测试数据");definition.put("summary","活动查询样本");definition.put("purpose","验证活动查询");
        definition.put("usageInstructions","使用前先只读确认对象存在");definition.put("environmentRef","test-env");definition.put("resultSource","AGENT_REPORTED");
        definition.put("admission",Map.of("admissionStatus","REUSABLE"));
        definition.put("records",List.of(Map.of("recordKey","1","name","图文活动","sourceObjectId","1","reusePurpose","只读查询","reuseConditions","仅限测试环境","cleanupStatus","RETAINED","values",Map.of("activityId","1"),"validUntil","2099-01-01T00:00:00Z")));
        var metadata=DataAssetMetadata.archiveReuse(definition,"source");
        assertEquals("验证活动查询",metadata.get("purpose"));
        assertEquals("2099-01-01T00:00:00Z",metadata.get("validUntil"));
        assertEquals("REUSABLE",DataAssetMetadata.reuseState("活动查询测试数据",metadata));
        assertNull(DataAssetMetadata.archiveReuse(Map.of("resultSource","AGENT_REPORTED","records",List.of(Map.of("id","1"))),"source"));
    }
    @Test void completeDeclarationCanBeReusableWithoutClaimingVerification() {
        var input = new java.util.LinkedHashMap<String,Object>();
        input.put("name", "活动查询测试数据"); input.put("summary", "图文与视频活动查询样本");
        input.put("purpose", "用于查询活动详情"); input.put("usageInstructions", "使用前只读确认对象存在");
        input.put("environmentRef", "test-env");
        input.put("records", List.of(Map.of("recordKey", "activity-1", "name", "图文活动", "sourceObjectId", "1",
                "reusePurpose", "查询活动", "reuseConditions", "仅限测试环境", "cleanupStatus", "RETAINED",
                "values", Map.of("id", "1"))));
        var result = new DatasetAdmissionService().assess(input);
        assertEquals("REUSABLE", result.get("admissionStatus"));
        assertEquals(true, result.get("requiresBusinessVerification"));
    }
    @Test void legacyDeclarationNeedsConfirmation() {
        var result = new DatasetAdmissionService().assess(Map.of("records", List.of(Map.of(
                "sourceObjectId", "activity-1", "reuseConditions", "仅限测试环境", "cleanupStatus", "保留本轮数据",
                "values", Map.of("activityId", "activity-1")))));
        assertEquals("PENDING_CONFIRMATION", result.get("admissionStatus"));
    }

    @Test void technicalNameCannotBeReusable() {
        var result = new DatasetAdmissionService().assess(Map.of("name", "execution-data-123", "records", List.of()));
        assertNotEquals("REUSABLE", result.get("admissionStatus"));
    }

    @Test void cleanedObjectCannotBeReusable() {
        var result = new DatasetAdmissionService().assess(Map.of("name", "活动查询数据", "records", List.of(Map.of(
                "sourceObjectId", "activity-1", "cleanupStatus", "CLEANED", "values", Map.of("id", "activity-1")))));
        assertEquals("UNAVAILABLE", result.get("admissionStatus"));
    }
}
