package io.metersphere.agent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class AgentCaseDTO {
    private String statusSource;

    @Schema(description = "正文未能读取时的错误码；非空时不得将此用例作为可执行定义")
    private String contentError;
    private String contentErrorTraceId;
    private java.util.Map<String, String> executionRef;
    private java.util.Map<String, Object> executionFacts;
    private String projectId;
    private String moduleId;
    private String versionId;
    private String reviewStatus;
    private Long updateTime;
    private String description;
    private List<io.metersphere.system.dto.sdk.TemplateCustomFieldDTO> customFields;
    @Schema(description = "功能用例 ID")
    private String caseId;

    @Schema(description = "用例编号")
    private Long num;

    @Schema(description = "用例名称")
    private String name;

    @Schema(description = "模块路径")
    private String modulePath;

    @Schema(description = "编辑模式 STEP/TEXT")
    private String caseEditType;

    @Schema(description = "标签")
    private List<String> tags;

    @Schema(description = "优先级")
    private String priority;

    @Schema(description = "前置条件")
    private String prerequisite;

    @Schema(description = "按依赖顺序排列的只读前置指引。需要核验当前数据，不代表已造数或已授权。")
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
    private List<java.util.Map<String,Object>> setupCases;

    @Schema(description = "测试计划 ID")
    private String testPlanId;

    @Schema(description = "计划关联 ID，回写时映射 TestPlanCaseRunRequest.id")
    private String testPlanCaseId;

    @Schema(description = "最近执行结果")
    private String lastExecuteResult;

    @Schema(description = "最后执行人用户 ID；指定测试计划时为计划关联用例的最后执行人，未执行时为空")
    private String lastExecuteUser;

    @Schema(description = "最后执行人姓名；用户不存在或未执行时可为空")
    private String lastExecuteUserName;

    @Schema(description = "步骤列表")
    private List<AgentCaseStepDTO> steps = new ArrayList<>();
}
