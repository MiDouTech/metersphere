package io.metersphere.agent.service;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;
class ExecutionPackageCompositionTests {
  Map<String,Object> schema(){return Map.of("type","object","properties",Map.of("id",Map.of("type","string")),"required",List.of("id"),"additionalProperties",false);}
  Map<String,Object> contract(){return new LinkedHashMap<>(Map.of("version","1.0","inputSchema",schema(),"outputSchema",schema(),"effects","READ_ONLY","resume","REEXECUTE_READ_ONLY","checkpointKeys",List.of("done"),"coveredAssertionKeys",List.of("assertion")));}
  @Test void legacyManifestIsCompatibleButRemoteSchemaAndUnsafeResumeAreRejected(){assertDoesNotThrow(()->ExecutionPackageCompositionContract.validateOptional(Map.of()));assertDoesNotThrow(()->ExecutionPackageCompositionContract.validateOptional(Map.of("compositionContract",contract())));var remote=contract();remote.put("inputSchema",Map.of("$ref","https://untrusted"));assertThrows(BusinessGovernanceException.class,()->ExecutionPackageCompositionContract.validateOptional(Map.of("compositionContract",remote)));var write=contract();write.put("effects","BUSINESS_WRITE");assertThrows(BusinessGovernanceException.class,()->ExecutionPackageCompositionContract.validateOptional(Map.of("compositionContract",write)));}
}
