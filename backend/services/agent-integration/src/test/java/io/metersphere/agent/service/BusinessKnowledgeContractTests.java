package io.metersphere.agent.service;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;
class BusinessKnowledgeContractTests {
 static Map<String,Object> fixture(){return new LinkedHashMap<>(Map.of("classification",new LinkedHashMap<>(Map.of("platform","平台","module","营销","page","创建","function","保存")),"branches",new ArrayList<>(List.of(branch()))));}
 static Map<String,Object> branch(){return new LinkedHashMap<>(Map.of("branchKey","create","purpose","创建活动","businessExplanation","输入本轮参数并保存","preconditions",List.of("已登录"),"parameters",new ArrayList<>(List.of(new LinkedHashMap<>(Map.of("key","name","type","STRING","required",true,"sourcePolicy","USER","constraints",Map.of("maxLength",20))))),"steps",new ArrayList<>(List.of(new LinkedHashMap<>(Map.of("stepKey","save","actionTemplate","填写名称并保存","inputBindings",List.of("name"),"expectedCheckpoint","保存成功")))),"expectedOutcome","按活动ID回查","rules",List.of("名称最多20字；password字段应从配置获取"),"applicability","授权角色"));}
 @SuppressWarnings("unchecked") static Map<String,Object> first(Map<String,Object> k){return (Map<String,Object>)((List<?>)k.get("branches")).getFirst();}
 static boolean valid(Map<String,Object> k){return Boolean.TRUE.equals(BusinessKnowledgeContract.validate(k).get("valid"));}
 @Test void validStructureAndStableNumbers(){var k=fixture();assertTrue(valid(k));assertTrue(BusinessKnowledgeContract.render(k).contains("稳定业务规则"));assertTrue(BusinessKnowledgeContract.render(k).contains("20"));}
 @Test void rejectsNullMissingAndCapacity(){assertFalse(valid(null));assertFalse(valid(Map.of()));var k=fixture();first(k).put("purpose","x".repeat(10001));assertFalse(valid(k));}
 @Test void classificationIsRequired(){var k=fixture();k.put("classification",Map.of());assertFalse(valid(k));}
 @Test void duplicateBranchRejected(){var k=fixture();k.put("branches",List.of(branch(),branch()));assertFalse(valid(k));}
 @Test void duplicateParametersAndStepsRejected(){for(String field:List.of("parameters","steps")){var k=fixture();var b=first(k);Object v=((List<?>)b.get(field)).getFirst();b.put(field,List.of(v,v));assertFalse(valid(k));}}
 @Test void invalidBindingAndTypeRejected(){var k=fixture();first(k).put("steps",List.of(Map.of("stepKey","save","actionTemplate","保存","expectedCheckpoint","成功","inputBindings",List.of("absent"))));assertFalse(valid(k));first(k).put("parameters",List.of(Map.of("key","bad key","type","ANY","required",true,"sourcePolicy","USER","constraints",Map.of())));assertFalse(valid(k));}
 @Test void instanceWarningPreservesValue(){var k=fixture();first(k).put("purpose","活动ID34665");assertTrue(valid(k));assertFalse(((List<?>)BusinessKnowledgeContract.validate(k).get("warnings")).isEmpty());assertTrue(BusinessKnowledgeContract.render(k).contains("34665"));}
 @Test void legacyProjectionDoesNotLeak(){var p=BusinessKnowledgeContract.project(Map.of("title","private","markdown","activity34665"));assertEquals(true,p.get("migrationRequired"));assertFalse(p.toString().contains("34665"));}
 @Test void projectionOnlyReturnsWhitelist(){var p=BusinessKnowledgeContract.project(Map.of("schemaVersion","2.0","knowledge",fixture(),"actualInputs","PRIVATE_FACT","source","PRIVATE_SOURCE","extra","PRIVATE_EXTRA","renderedMarkdown","PRIVATE_MARKDOWN"));assertEquals(Set.of("schemaVersion","projection","knowledge","renderedMarkdown"),p.keySet());assertFalse(p.toString().contains("PRIVATE"));}
 @Test void secretsAreRejectedWithoutEcho(){var k=fixture();first(k).put("purpose","password=topsecret");assertFalse(valid(k));assertFalse(BusinessKnowledgeContract.validate(k).toString().contains("topsecret"));assertThrows(BusinessGovernanceException.class,()->BusinessKnowledgeContract.requireValid(k));}
 @Test void downloadableSchemaTwoExamplePassesRealServerContract() throws Exception {
   java.nio.file.Path root=java.nio.file.Path.of("").toAbsolutePath();
   while(!java.nio.file.Files.exists(root.resolve("docs/contracts/business-knowledge-schema2-example.json")))root=root.getParent();
   var payload=BusinessKnowledgeService.read(java.nio.file.Files.readString(root.resolve("docs/contracts/business-knowledge-schema2-example.json")));
   var validation=BusinessKnowledgeContract.validate(BusinessKnowledgeService.object(payload.get("knowledge")));
   assertEquals(true,validation.get("valid"),validation.toString());
 }
 @SuppressWarnings("unchecked") @Test void incompleteSourcePolicyAlwaysReturnsPathErrors(){for(Object value:Arrays.asList(null,42,"UNKNOWN")){var k=fixture();var parameter=(Map<String,Object>)((List<?>)first(k).get("parameters")).getFirst();parameter.put("sourcePolicy",value);var result=assertDoesNotThrow(()->BusinessKnowledgeContract.validate(k));assertEquals(false,result.get("valid"));assertTrue(result.get("errors").toString().contains("knowledge.branches[0].parameters[0].sourcePolicy"));}var k=fixture();((Map<?,?>)((List<?>)first(k).get("parameters")).getFirst()).remove("sourcePolicy");assertFalse(valid(k));}
 @Test void nullAndNonStringMapKeysAreSafe(){var k=fixture();k.put(null,"not-secret");assertDoesNotThrow(()->BusinessKnowledgeContract.validate(k));assertFalse(valid(k));}
}
