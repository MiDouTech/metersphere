package io.metersphere.agent.service;

import java.util.*;

/** Conservative observations only. Counts alone never interrupt or exclude work. */
public final class ExecutionAdvicePolicy {
  public List<Map<String,Object>> detect(List<Map<String,Object>> events,String coverage,long now){
    if(!"ACTION_SUMMARY".equals(coverage)||events.isEmpty())return List.of();
    var window=events.stream().filter(e->time(e)>=now-600000).sorted(Comparator.comparingLong(this::time)).toList();
    if(window.isEmpty()||window.stream().anyMatch(e->!"NONE".equals(e.get("progressKind"))||e.get("waitUntil") instanceof Number n&&n.longValue()>now))return List.of();
    Map<List<Object>,List<Map<String,Object>>> groups=new LinkedHashMap<>();
    for(var e:window)groups.computeIfAbsent(List.of(e.get("itemKey"),e.get("kind"),e.get("operationFingerprint"),e.get("purpose")),k->new ArrayList<>()).add(e);
    for(var group:groups.values()){
      if(!Objects.equals(group.getFirst().get("kind"),window.getLast().get("kind"))||!Objects.equals(group.getFirst().get("itemKey"),window.getLast().get("itemKey"))||!Objects.equals(group.getFirst().get("operationFingerprint"),window.getLast().get("operationFingerprint"))||!Objects.equals(group.getFirst().get("purpose"),window.getLast().get("purpose")))continue;
      if(group.stream().map(e->e.get("informationFingerprint")).filter(Objects::nonNull).distinct().count()>1)continue;
      var first=group.getFirst();long span=time(group.getLast())-time(first);String kind=String.valueOf(first.get("kind"));
      if("READ_CONTEXT".equals(kind)&&group.size()>=5&&span>=120000)return List.of(candidate("REPEATED_CONTEXT",first,"相同资料版本和目的被重复读取，尚未观察到新信息","复用已经确认的资料，明确仍缺的信息后再定向补读"));
      if("ACT".equals(kind)&&group.size()>=3&&span>=120000&&group.stream().allMatch(e->"FAILED".equals(e.get("resultCategory")))&&group.stream().map(e->e.get("errorCategory")).distinct().count()==1&&!group.stream().anyMatch(e->Boolean.TRUE.equals(e.get("retryWithinBudget"))))return List.of(candidate("REPEATED_FAILURE",first,"同一路径连续失败且没有新增证据","核对失败原因并调整方法；只有外部条件确实缺失才暂挂相关步骤"));
    }
    var navigation=window.stream().filter(e->"NAVIGATE".equals(e.get("kind"))).toList();
    if(navigation.size()>=6&&time(navigation.getLast())-time(navigation.getFirst())>=180000&&navigation.stream().map(e->e.get("operationFingerprint")).distinct().count()==2&&navigation.stream().map(e->e.get("purpose")).distinct().count()==1&&navigation.stream().map(e->e.get("itemKey")).distinct().count()==1&&navigation.stream().map(e->e.get("informationFingerprint")).filter(Objects::nonNull).distinct().count()<=1&&Objects.equals(navigation.getLast().get("itemKey"),window.getLast().get("itemKey"))&&"NAVIGATE".equals(window.getLast().get("kind")))return List.of(candidate("PAGE_OSCILLATION",navigation.getLast(),"页面往返尚未产生新信息或断言结果","保持当前验证目标，先完成一个可核对步骤；必要的独立对照可说明后继续"));
    return List.of();
  }
  private long time(Map<String,Object> e){return e.get("receivedAt") instanceof Number n?n.longValue():0;}
  static Map<String,Object> candidate(String rule,Map<String,Object> event,String reason,String next){return Map.of("ruleId",rule,"itemKey",Objects.toString(event.get("itemKey"),""),"operationFingerprint",Objects.toString(event.get("operationFingerprint"),"boundary"),"reason",reason,"nextAction",next);}
}
