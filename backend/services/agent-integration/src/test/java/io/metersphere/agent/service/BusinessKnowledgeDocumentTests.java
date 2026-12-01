package io.metersphere.agent.service;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class BusinessKnowledgeDocumentTests {
 static Map<String,Object> fixture() { return new LinkedHashMap<>(Map.of("title","订单处理","process","订单流程","businessScope","零售订单","businessGoal","形成有效订单","preconditions",List.of(),"operations",List.of(Map.of("operationKey","create","title","创建订单","steps",List.of(Map.of("stepKey","save","title","保存","content","填写订单并保存")))),"relatedProcesses",List.of(),"businessRules",List.of("数量至少为1"))); }
 @Test void documentAndProjection() { var k=fixture(); assertEquals(true,BusinessKnowledgeContract.validate(k).get("valid")); String md=BusinessKnowledgeContract.render(k); assertTrue(md.startsWith("# 订单处理")); assertTrue(md.contains("### 创建订单")); assertTrue(md.contains("#### step 1 保存")); assertFalse(md.contains("输入参数")); assertEquals("3.0",BusinessKnowledgeContract.project(Map.of("schemaVersion","3.0","knowledge",k)).get("schemaVersion")); assertEquals("填写订单并保存",((Map<?,?>)((List<?>)BusinessKnowledgeContract.branches(k).get(0).get("steps")).get(0)).get("content")); }
 @Test void invalidFieldsAndLimits() { var k=fixture(); k.put("supportRecordIds",List.of()); assertEquals(false,BusinessKnowledgeContract.validate(k).get("valid")); k=fixture(); k.put("title","x".repeat(256)); assertEquals(false,BusinessKnowledgeContract.validate(k).get("valid")); k=fixture(); k.put("process","password=secret123"); assertEquals(false,BusinessKnowledgeContract.validate(k).get("valid")); }
 @Test void stableNumbersAndChapterOrder() {
  var k=fixture(); k.put("businessRules",List.of("订单有效期30天，满100元免运费，年度2026规则"));
  assertEquals(true,BusinessKnowledgeContract.validate(k).get("valid"));
  String md=BusinessKnowledgeContract.render(k);int previous=-1;
  for(String title:List.of("## 流程","## 业务范围","## 业务目标","## 前置条件","## 操作分支","## 关联流程","## 业务规则")){int index=md.indexOf(title);assertTrue(index>previous,title);previous=index;}
 }
 @Test void rejectsInvalidKeysAndAggregateCapacityWithoutThrowing() {
  var k=fixture();k.put(null,"invalid");assertEquals(false,BusinessKnowledgeContract.validate(k).get("valid"));
  Map raw=fixture();raw.put(123,"invalid");assertEquals(false,BusinessKnowledgeContract.validate(raw).get("valid"));
  k=fixture();k.put("businessRules",Collections.nCopies(100,"文".repeat(6000)));
  Map<String,Object> result=BusinessKnowledgeContract.validate(k);assertEquals(false,result.get("valid"));
  assertTrue(((List<Map<String,String>>)result.get("errors")).stream().anyMatch(e->"CAPACITY".equals(e.get("code"))));
 }}
