package io.metersphere.agent.service;

import io.metersphere.agent.dto.AgentCaseDTO;
import io.metersphere.agent.dto.AgentCaseStepDTO;
import io.metersphere.sdk.exception.MSException;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DirectCaseIntentTest {
    private final AgentCaseDTO source = new AgentCaseDTO();
    private static final String HASH="a".repeat(64), POLICY="b".repeat(64);
    DirectCaseIntentTest() {
        source.setProjectId("p"); source.setCaseId("case"); source.setName("验证到账");
        for (var action:List.of("必须从账单进入","打开交易详情")) {
            var row=new AgentCaseStepDTO();row.setDesc(action);row.setExpected("显示金额");
            source.getSteps().add(row);
        }
    }
    private Map<String,Object> guide() {return DirectCaseIntent.describe(source,HASH,true);}
    private String ref(int num) {
        return (String)((Map<?,?>)((List<?>)guide().get("steps")).get(num-1)).get("stepRef");
    }
    private String check(Map<String,Object> fields) {
        return DirectCaseIntent.check(fields,guide(),HASH,POLICY);
    }
    @Test void pathChangeNeedsReviewAndNeverOverridesHardConstraints() {
        Map<String,Object> input=new HashMap<>(Map.of("contentHash",HASH,"policyHash",POLICY,
            "originalStepNum",1,"stepRef",ref(1),"path","EQUIVALENT","conditionsChecked",true));
        assertEquals("RESTORE_ORIGINAL_PATH",check(input));
        input.put("originalStepNum",2);
        assertEquals("RESELECT_ORIGINAL_STEP",check(input));
        input.put("stepRef",ref(2));
        assertEquals("REVIEW_EQUIVALENCE",check(input));
        input.put("equivalenceChecked",true);
        assertEquals("VERIFY_CURRENT_OUTCOME",check(input));
        input.put("conditionsChecked",false);
        assertEquals("CHECK_PREREQUISITES",check(input));
        source.setPrerequisite("只能使用原始入口");
        assertEquals("RESTORE_ORIGINAL_PATH",check(input));
        input.put("policyHash",HASH);
        assertEquals("REFRESH_CHANGED_CONTRACT",check(input));
    }
    @Test void crossCaseOrMixedReferencesCannotBeSubmitted() {
        var one=ref(1);var two=ref(2);
        assertNotEquals(one,two);
        var positions=Map.<String,Object>of("originalStepNums",List.of(1,2));
        var valid=Map.<String,Object>of("originalStepNums",List.of(1,2),"stepRefs",List.of(one,two));
        DirectCaseIntent.validateReferences(source,HASH,List.of(positions));
        DirectCaseIntent.validateReferences(source,HASH,List.of(valid));
        assertThrows(MSException.class,()->DirectCaseIntent.validateReferences(source,HASH,List.of(valid,positions)));
        assertThrows(MSException.class,()->DirectCaseIntent.validateReferences(source,HASH,List.of(
            Map.of("originalStepNums",List.of(2,1),"stepRefs",List.of(one,two)))));
        source.setCaseId("other");
        assertThrows(MSException.class,()->DirectCaseIntent.validateReferences(source,HASH,List.of(valid)));
    }
    @Test void unreadableAndTextCasesDoNotProceed() {
        assertEquals("CLARIFY_CASE",DirectCaseIntent.describe(source,HASH,false).get("next"));
        source.getSteps().getFirst().setExpected(" ");
        assertEquals("CLARIFY_CASE",guide().get("next"));
        assertFalse(guide().toString().contains("交易详情"));
    }
}
