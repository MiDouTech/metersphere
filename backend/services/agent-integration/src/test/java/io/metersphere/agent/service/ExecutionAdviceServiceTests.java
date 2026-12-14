package io.metersphere.agent.service;

import static org.junit.jupiter.api.Assertions.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class ExecutionAdviceServiceTests extends ExecutionPlanServiceTests {
  ExecutionAdviceService advice(){return new ExecutionAdviceService(service,new ExecutionActivityService(service,new ExecutionFlowRepository(jdbc)),new ExecutionFlowRepository(jdbc),Clock.fixed(Instant.ofEpochMilli(1000000),ZoneOffset.UTC));}
  Map<String,Object> boundary(String id){var b=new LinkedHashMap<String,Object>(identity);b.putAll(Map.of("requestId",id,"boundaryId",id,"kind","CASE_END","itemKey","a","progressRevision",service.get(identity).get("revision")));return b;}
  @Test void observeModeDoesNotDeliverAdviceAndReadDoesNotEvaluate(){plan();var a=advice();assertEquals("OBSERVE",a.policy(identity).get("mode"));assertTrue(((List<?>)a.boundary(boundary("end-a")).get("advice")).isEmpty());assertTrue(((List<?>)a.list(identity).get("items")).isEmpty());}
  @Test void localBlockCanSuggestIndependentWorkOnlyAtBoundary(){plan();jdbc.update("UPDATE agent_execution_flow_policy SET mode='ADVISE'");var a=advice();a.savePolicy(req("policy",0,Map.of("mode","ADVISE")));move("a","PENDING","SUSPENDED",1,Map.of("suspension",Map.of("missingCondition","external fixture","requiredSupport","fixture","recoverySteps","read back","evidenceRefs",List.of("event-1"))));move("b","PENDING","READY",2,Map.of());var result=a.boundary(boundary("blocked"));assertEquals(1,((List<?>)result.get("advice")).size());assertEquals(result,a.boundary(boundary("blocked")));assertTrue(((List<?>)a.boundary(boundary("again")).get("advice")).isEmpty());}
  void blockedAndReady(){plan();move("a","PENDING","SUSPENDED",1,Map.of("suspension",Map.of("missingCondition","external fixture","requiredSupport","fixture","recoverySteps","read back","evidenceRefs",List.of("event-1"))));move("b","PENDING","READY",2,Map.of());}
  @Test void switchingFromObservationDoesNotSuppressFirstRealSuggestion(){blockedAndReady();var a=advice();assertTrue(((List<?>)a.boundary(boundary("observe")).get("advice")).isEmpty());a.savePolicy(req("enable",0,Map.of("mode","ADVISE")));assertEquals(1,((List<?>)a.boundary(boundary("advise")).get("advice")).size());}
  @Test void resolvedWorkExpiresOldPendingSuggestion(){blockedAndReady();var a=advice();a.savePolicy(req("enable",0,Map.of("mode","ADVISE")));a.boundary(boundary("advise"));move("b","READY","RUNNING",3,Map.of());move("b","RUNNING","COMPLETED",4,Map.of("stepResults",List.of(Map.of("stepKey","one","verdict","PASS","observationRef","event-b-one"))));a.boundary(boundary("finished"));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM agent_execution_advice WHERE status='PENDING'",Integer.class));}
  @Test void rateLimitExpiryCooldownAndNecessaryWorkAreQuiet(){
    blockedAndReady();var a=advice();a.savePolicy(req("enable",0,Map.of("mode","ADVISE")));
    var first=(Map<String,Object>)((List<?>)a.boundary(boundary("first")).get("advice")).getFirst();
    var response=new LinkedHashMap<String,Object>(identity);response.putAll(Map.of("requestId","necessary","adviceId",first.get("id"),"expectedRevision",1,"outcome","DISMISSED","reasonCategory","NECESSARY_WORK","reason","waiting for read back"));a.respond(response);
    var payload=ExecutionFlowSupport.read(jdbc.queryForObject("SELECT payload_json FROM agent_execution_advice",String.class));payload.put("suppressedUntil",1000001);jdbc.update("UPDATE agent_execution_advice SET create_time=?,payload_json=?",-300000,ExecutionFlowSupport.write(payload));
    assertTrue(((List<?>)a.boundary(boundary("suppressed")).get("advice")).isEmpty());
    payload.put("suppressedUntil",999999);jdbc.update("UPDATE agent_execution_advice SET payload_json=?",ExecutionFlowSupport.write(payload));
    assertEquals(1,((List<?>)a.boundary(boundary("after-cooldown")).get("advice")).size());
    jdbc.update("UPDATE agent_execution_advice SET expire_time=? WHERE status='PENDING'",999999);
    assertTrue(((List<?>)a.boundary(boundary("expired")).get("advice")).isEmpty());
    assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM agent_execution_advice WHERE status='PENDING'",Integer.class));
    a.savePolicy(req("off",1,Map.of("mode","OFF")));assertTrue(((List<?>)a.boundary(boundary("off-boundary")).get("advice")).isEmpty());
  }
  @Test void threeSuggestionsPerHourCapEvenWithDifferentDedupe(){
    blockedAndReady();var a=advice();a.savePolicy(req("enable",0,Map.of("mode","ADVISE")));a.boundary(boundary("first"));
    jdbc.update("UPDATE agent_execution_advice SET status='RESOLVED',create_time=?,dedupe_key='other'",300000);
    jdbc.update("INSERT INTO agent_execution_advice SELECT 'second',session_id,'other2',rule_id,policy_version,status,revision,through_sequence,payload_json,expire_time,create_time,responded_at FROM agent_execution_advice WHERE id<>'second'");
    jdbc.update("INSERT INTO agent_execution_advice SELECT 'third',session_id,'other3',rule_id,policy_version,status,revision,through_sequence,payload_json,expire_time,create_time,responded_at FROM agent_execution_advice WHERE id NOT IN ('second','third')");
    assertTrue(((List<?>)a.boundary(boundary("limited")).get("advice")).isEmpty());
    assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM agent_execution_advice",Integer.class));
  }
  @Test void offModeStopsAutomaticActivityStorageWithoutChangingPlan(){plan();advice().savePolicy(req("off",0,Map.of("mode","OFF")));var args=new LinkedHashMap<String,Object>(identity);args.put("requestId","off-events");args.put("events",List.of(Map.of("clientEventId","e","sequence",1,"kind","OBSERVE","progressKind","NONE","operationFingerprint","same","purpose","check","itemKey","a")));var response=new ExecutionActivityService(service,new ExecutionFlowRepository(jdbc)).append(args);assertEquals(true,response.get("observationSkipped"));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM agent_execution_activity",Integer.class));assertEquals(1,service.get(identity).get("revision"));}
  @Test void staleBoundaryAndDisabledReplayNeverRedeliverAdvice(){blockedAndReady();var a=advice();a.savePolicy(req("enable",0,Map.of("mode","ADVISE")));var stale=boundary("stale");stale.put("progressRevision",0);assertTrue(((List<?>)a.boundary(stale).get("advice")).isEmpty());var current=boundary("current");assertEquals(1,((List<?>)a.boundary(current).get("advice")).size());a.savePolicy(req("off-again",1,Map.of("mode","OFF")));assertTrue(((List<?>)a.boundary(current).get("advice")).isEmpty());}
  @Test void expiredAdviceHistoryDoesNotNeedAnotherBoundary(){blockedAndReady();var a=advice();a.savePolicy(req("enable",0,Map.of("mode","ADVISE")));a.boundary(boundary("current"));jdbc.update("UPDATE agent_execution_advice SET expire_time=999999");assertEquals("EXPIRED",((Map<?,?>)((List<?>)a.list(identity).get("items")).getFirst()).get("status"));}
}
