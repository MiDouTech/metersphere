package io.metersphere.agent.service;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class ExecutionCaseCoverageTests {
  @Test void casePlanMustPreserveAllOriginalStepsAndExpectedHashes(){var definition=Map.<String,Object>of("contentHash","a".repeat(64),"case",Map.of("steps",List.of(Map.of("id","step1","expected","original"),Map.of("id","step2","expected","other"))));var plan=new LinkedHashMap<String,Object>(Map.of("caseHash","a".repeat(64),"steps",List.of(Map.of("stepKey","step1","required",true,"expectedHash",org.apache.commons.codec.digest.DigestUtils.sha256Hex("original")))));assertThrows(BusinessGovernanceException.class,()->ExecutionPlanService.validateCaseDefinition(plan,definition));plan.put("steps",List.of(Map.of("stepKey","step1","required",true,"expectedHash",org.apache.commons.codec.digest.DigestUtils.sha256Hex("original")),Map.of("stepKey","step2","required",true,"expectedHash",org.apache.commons.codec.digest.DigestUtils.sha256Hex("other"))));assertDoesNotThrow(()->ExecutionPlanService.validateCaseDefinition(plan,definition));}
  @org.junit.jupiter.api.Test void textCaseWithoutPersistentStepIdUsesFrozenPosition(){var step=java.util.Map.<String,Object>of("num",1,"expected","real expected");var contract=java.util.Map.<String,Object>of("contentHash","h","case",java.util.Map.of("steps",java.util.List.of(step)));var item=java.util.Map.<String,Object>of("caseHash","h","steps",java.util.List.of(java.util.Map.of("stepKey","position:1","required",true,"expectedHash",org.apache.commons.codec.digest.DigestUtils.sha256Hex("real expected"))));org.junit.jupiter.api.Assertions.assertDoesNotThrow(()->ExecutionPlanService.validateCaseDefinition(item,contract));}
}
