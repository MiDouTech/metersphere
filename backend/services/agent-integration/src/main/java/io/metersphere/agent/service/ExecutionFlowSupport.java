package io.metersphere.agent.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.metersphere.agent.security.BusinessAssetSafety;
import java.util.*;
import org.apache.commons.codec.digest.DigestUtils;

final class ExecutionFlowSupport {
  private static final ObjectMapper JSON=new ObjectMapper();
  static BusinessGovernanceException error(String code,String message){return new BusinessGovernanceException(code,message);}
  static String text(Map<String,Object> m,String key,int max){Object v=m.get(key);if(!(v instanceof String s)||s.isBlank()||s.length()>max)throw error("FLOW_TRANSITION_INVALID","执行信息缺失或无效").atField(key);return s;}
  static long number(Map<String,Object> m,String key){Object v=m.get(key);if(!(v instanceof Number n)||n.longValue()<0||n.doubleValue()!=n.longValue())throw error("FLOW_TRANSITION_INVALID","执行版本或序号无效").atField(key);return n.longValue();}
  @SuppressWarnings("unchecked") static Map<String,Object> object(Object v){if(!(v instanceof Map<?,?>))throw error("FLOW_TRANSITION_INVALID","执行信息应为对象");return (Map<String,Object>)v;}
  @SuppressWarnings("unchecked") static List<Map<String,Object>> items(Object v,int max){if(!(v instanceof List<?> l)||l.size()>max||l.stream().anyMatch(x->!(x instanceof Map)))throw error("FLOW_PAYLOAD_TOO_LARGE","执行条目结构或数量无效");return (List<Map<String,Object>>)v;}
  static List<String> strings(Object v,int max){if(!(v instanceof List<?> l)||l.size()>max||l.stream().anyMatch(x->!(x instanceof String s)||s.isBlank()||s.length()>128))throw error("FLOW_TRANSITION_INVALID","执行标识列表无效");return l.stream().map(String.class::cast).toList();}
  static String write(Object v){try{return JSON.writeValueAsString(sorted(v));}catch(Exception e){throw error("FLOW_TRANSITION_INVALID","执行信息无法保存");}}
  private static Object sorted(Object v){if(v instanceof Map<?,?> m){var r=new TreeMap<String,Object>();m.forEach((k,x)->r.put(k.toString(),sorted(x)));return r;}if(v instanceof List<?> l)return l.stream().map(ExecutionFlowSupport::sorted).toList();return v;}
  static Map<String,Object> read(String s){try{return JSON.readValue(s,new TypeReference<>(){});}catch(Exception e){throw error("FLOW_TRANSITION_INVALID","执行信息暂时无法读取");}}
  static String hash(Object v){return DigestUtils.sha256Hex(write(v));}
  static void validate(Map<String,Object> request){if(write(request).getBytes(java.nio.charset.StandardCharsets.UTF_8).length>131072)throw error("FLOW_PAYLOAD_TOO_LARGE","执行摘要过大，请分批提交");if(BusinessAssetSafety.secretPath(request).isPresent())throw error("FLOW_TRANSITION_INVALID","执行摘要不能包含凭据实际值");}
}
