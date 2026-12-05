package io.metersphere.agent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
public class AgentBugUpdateRequest {
    @Schema(description = "项目ID", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank
    private String projectId;

    @Schema(description = "缺陷ID", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank
    private String bugId;

    @Schema(description = "标题；空则不改")
    private String title;

    @Schema(description = "Unix milliseconds; omitted preserves, null clears")
    private Long expectedResolveTime;
    @com.fasterxml.jackson.annotation.JsonIgnore
    private boolean expectedResolveTimePresent;
    public void setExpectedResolveTime(Long value) {
        this.expectedResolveTime = value;
        this.expectedResolveTimePresent = true;
    }


    @com.fasterxml.jackson.annotation.JsonSetter("expectedResolveTime")
    public void readExpectedResolveTime(com.fasterxml.jackson.databind.JsonNode value) {
        var args=new java.util.HashMap<String,Object>();
        Object timestamp=value==null || value.isNull()?null:
                value.isNumber()?value.numberValue():value.asText();
        args.put("expectedResolveTime",timestamp);
        validateExpectedResolveTime(args);
        setExpectedResolveTime(timestamp==null?null:((Number)timestamp).longValue());
    }

    public static void validateExpectedResolveTime(java.util.Map<String,Object> args) {
        Object value=args.get("expectedResolveTime");
        if(value==null)return;
        if(!(value instanceof Number number))throw new io.metersphere.sdk.exception.MSException("AGENT_VALIDATION_ERROR");
        try {
            long timestamp=new java.math.BigDecimal(number.toString()).longValueExact();
            if(timestamp<0 || timestamp>253402271999999L)throw new ArithmeticException();
        } catch(ArithmeticException | NumberFormatException invalid) {
            throw new io.metersphere.sdk.exception.MSException("AGENT_VALIDATION_ERROR");
        }
    }

    @Schema(description = "描述；空则不改")
    private String description;

    @Schema(description = "标签；null 不改，空数组清空")
    private List<String> tags;

    @Schema(description = "模板ID；空则沿用原模板")
    private String templateId;

    @Schema(description = "自定义字段 fieldId -> value（含状态/处理人等模板字段）")
    private Map<String, String> customFields;

    @Schema(description = "乐观锁：期望的 updateTime")
    private Long expectedUpdateTime;

    @Schema(description = "临时附件 ID 列表（purpose=BUG_DETAIL）")
    private List<String> attachmentIds;

    @Schema(description = "新增关联用例 ID 列表")
    private List<String> addCaseIds;

    @Schema(description = "解除关联关系 ID 列表")
    private List<String> removeRelationIds;

    @Schema(description = "幂等键")
    private String requestId;
}
