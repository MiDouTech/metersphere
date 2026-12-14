package io.metersphere.agent.service;

import static io.metersphere.agent.service.ExecutionFlowSupport.*;
import java.util.*;

/** Bounded inert schema subset. No remote references or executable validation. */
public final class ExecutionPackageCompositionContract {
  private ExecutionPackageCompositionContract(){}
  public static void validateOptional(Map<String,Object> manifest){
    if(!manifest.containsKey("compositionContract"))return;var contract=object(manifest.get("compositionContract"));
    if(!Set.of("version","inputSchema","outputSchema","effects","resume","checkpointKeys","coveredAssertionKeys").containsAll(contract.keySet())||!"1.0".equals(contract.get("version")))throw error("EXECUTION_PACKAGE_VALIDATION","组合契约格式无效");
    schema(object(contract.get("inputSchema")),0);schema(object(contract.get("outputSchema")),0);
    String effects=text(contract,"effects",32),resume=text(contract,"resume",32);
    if(!Set.of("READ_ONLY","BUSINESS_WRITE").contains(effects)||!Set.of("REEXECUTE_READ_ONLY","RECONCILE_REQUIRED","MANUAL").contains(resume)||effects.equals("BUSINESS_WRITE")&&resume.equals("REEXECUTE_READ_ONLY"))throw error("EXECUTION_PACKAGE_VALIDATION","有业务副作用的节点必须先核对结果再恢复");
    for(String key:List.of("checkpointKeys","coveredAssertionKeys")){var values=strings(contract.get(key),100);if(values.isEmpty()||new HashSet<>(values).size()!=values.size())throw error("EXECUTION_PACKAGE_VALIDATION","组合步骤及断言标识无效");}
  }
  private static void schema(Map<String,Object> s,int depth){
    if(depth>12||!Set.of("type","properties","required","additionalProperties","items","enum","minLength","maxLength","minimum","maximum","minItems","maxItems").containsAll(s.keySet())||!Set.of("object","array","string","number","integer","boolean").contains(s.get("type")))throw error("EXECUTION_PACKAGE_VALIDATION","组合参数只支持受限的静态结构，不支持远程引用");
    if(s.containsKey("properties")){var properties=object(s.get("properties"));if(properties.size()>100)throw error("EXECUTION_PACKAGE_VALIDATION","组合参数字段过多");for(var child:properties.values())schema(object(child),depth+1);}
    if(s.containsKey("items"))schema(object(s.get("items")),depth+1);
    if(s.containsKey("required")){var required=strings(s.get("required"),100);if(new HashSet<>(required).size()!=required.size()||!object(s.getOrDefault("properties",Map.of())).keySet().containsAll(required))throw error("EXECUTION_PACKAGE_VALIDATION","必填字段应属于已声明属性");}
    if(s.containsKey("additionalProperties")&&!(s.get("additionalProperties") instanceof Boolean))throw error("EXECUTION_PACKAGE_VALIDATION","额外字段约束无效");
    if(s.containsKey("enum")&&(!(s.get("enum") instanceof List<?> e)||e.isEmpty()||e.size()>100))throw error("EXECUTION_PACKAGE_VALIDATION","枚举字段无效");
    for(String field:List.of("minLength","maxLength","minimum","maximum","minItems","maxItems"))if(s.containsKey(field)&&!(s.get(field) instanceof Number))throw error("EXECUTION_PACKAGE_VALIDATION","组合参数边界必须为数值");
    for(String field:List.of("minLength","maxLength","minItems","maxItems"))if(s.get(field) instanceof Number n&&(n.longValue()<0||n.doubleValue()!=n.longValue()))throw error("EXECUTION_PACKAGE_VALIDATION","长度和数量边界必须为非负整数");
    for(String[] bounds:List.of(new String[]{"minLength","maxLength"},new String[]{"minItems","maxItems"},new String[]{"minimum","maximum"}))if(s.get(bounds[0]) instanceof Number min&&s.get(bounds[1]) instanceof Number max&&min.doubleValue()>max.doubleValue())throw error("EXECUTION_PACKAGE_VALIDATION","组合参数下界不能大于上界");
  }
}
