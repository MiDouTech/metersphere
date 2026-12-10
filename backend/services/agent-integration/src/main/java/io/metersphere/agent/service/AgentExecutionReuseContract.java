package io.metersphere.agent.service;

import java.util.*;

/** Portable contracts shared by package validation, verdict mapping and recovery. */
public final class AgentExecutionReuseContract {
    private AgentExecutionReuseContract() {}

    public static void validateManifest(Map<String,Object> manifest) {
        ExecutionPackageCompositionContract.validateOptional(manifest);
        require("execution-package.v1".equals(manifest.get("schemaVersion")), "执行包格式版本不受支持");
        require(Set.of("PLAYWRIGHT", "PYWINAUTO", "ANDROID_ACCESSIBILITY", "IOS").contains(text(manifest,"engine")), "请选择有效执行引擎");
        for (String key : List.of("engineVersion", "environmentRef", "role")) text(manifest,key);
        require(text(manifest,"caseHash").matches("[a-fA-F0-9]{64}"), "用例版本校验值无效");
        String path=text(manifest,"entrypoint");
        require(!path.startsWith("/") && !path.contains("\\") && !path.contains(":") &&
            Arrays.stream(path.split("/",-1)).noneMatch(p -> p.isBlank() || p.equals(".") || p.equals("..")), "执行入口必须是包内相对路径");
    }

    public static void validateCoverage(List<Map<String,Object>> results, int originalStepCount) {
        require(originalStepCount > 0 && results != null && !results.isEmpty() && results.size() <= 1000, "缺少有效断言覆盖");
        var covered=new HashSet<Integer>();
        var ids=new HashSet<String>();
        for (var result:results) {
            require(ids.add(text(result,"assertionId")), "断言标识不能重复");
            String status=text(result,"status");
            require(Set.of("PASS","FAIL","BLOCKED","NOT_EXECUTED","NOT_APPLICABLE").contains(status), "断言状态无效");
            text(result,"actual");
            if (!Set.of("PASS","FAIL").contains(status)) text(result,"reason");
            if (Set.of("PASS","FAIL").contains(status)) require(result.get("evidenceIds") instanceof List<?> evidence && !evidence.isEmpty(), "已执行断言需要证据引用");
            require(result.get("originalStepNums") instanceof List<?>, "缺少原步骤映射");
            for (Object value:(List<?>)result.get("originalStepNums")) {
                require(value instanceof Integer, "步骤位置必须为整数");
                int position=(Integer)value;
                require(position>=1 && position<=originalStepCount, "原步骤映射超出范围");
                covered.add(position);
            }
        }
        require(covered.size()==originalStepCount, "原步骤覆盖不完整，请说明未验证项");
    }

    public static List<String> pendingReconciliation(Map<String,Object> state) {
        var pending=new ArrayList<String>();
        if (state.get("actions") instanceof List<?> actions) for(Object item:actions) {
            require(item instanceof Map<?,?>, "动作状态格式无效");
            var action=(Map<?,?>)item;
            if (Boolean.TRUE.equals(action.get("sideEffect")) && !"CONFIRMED".equals(action.get("status"))) {
                Object key=action.get("operationKey");
                require(key instanceof String && !((String)key).isBlank(), "缺少动作标识");
                pending.add((String)key);
            }
        }
        return List.copyOf(pending);
    }

    public static String caseResult(List<String> statuses) {
        require(statuses!=null && !statuses.isEmpty(), "缺少断言结果");
        for(String status:statuses)require(Set.of("PASS","FAIL","BLOCKED","NOT_EXECUTED","NOT_APPLICABLE").contains(status),"断言状态无效");
        if(statuses.contains("FAIL"))return "ERROR";
        if(statuses.contains("BLOCKED"))return "BLOCKED";
        if(statuses.contains("NOT_EXECUTED"))return "PENDING";
        if(statuses.stream().allMatch("NOT_APPLICABLE"::equals))return "SKIP";
        return "SUCCESS";
    }

    public static List<Map<String,Object>> mappedSteps(List<Map<String,Object>> assertions,int originalStepCount) {
        validateCoverage(assertions,originalStepCount);
        var steps=new ArrayList<Map<String,Object>>();
        for(var assertion:assertions)for(Object step:(List<?>)assertion.get("originalStepNums")){
            var mapped=new LinkedHashMap<String,Object>();mapped.put("stepNum",step);mapped.put("actual",assertion.get("actual"));
            mapped.put("result",caseResult(List.of(text(assertion,"status"))));mapped.put("assertionId",assertion.get("assertionId"));
            if(assertion.containsKey("evidenceIds"))mapped.put("evidenceIds",assertion.get("evidenceIds"));
            if(assertion.containsKey("reason"))mapped.put("reason",assertion.get("reason"));steps.add(mapped);
        }
        return steps;
    }

    public static String text(Map<String,Object> map,String key) {
        Object value=map.get(key);
        require(value instanceof String && !((String)value).isBlank() && ((String)value).length()<=20000, "缺少或无效字段："+key);
        return (String)value;
    }
    private static void require(boolean valid,String message) {
        if(!valid) throw new BusinessGovernanceException("EXECUTION_REUSE_VALIDATION",message);
    }
}
