package io.metersphere.agent.service;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AgentExecutionReuseContractTests {
    @Test void manifestRequiresPortableRuntimeAndRejectsTraversal() {
        var manifest = new LinkedHashMap<String,Object>();
        manifest.put("schemaVersion", "execution-package.v1");
        manifest.put("engine", "PLAYWRIGHT");
        manifest.put("engineVersion", "1.54.2");
        manifest.put("entrypoint", "tests/activity.spec.ts");
        manifest.put("caseHash", "a".repeat(64));
        manifest.put("environmentRef", "test");
        manifest.put("role", "operator");
        assertDoesNotThrow(() -> AgentExecutionReuseContract.validateManifest(manifest));
        manifest.put("entrypoint", "../outside.ts");
        assertThrows(RuntimeException.class, () -> AgentExecutionReuseContract.validateManifest(manifest));
        manifest.put("entrypoint", "C:/outside.ts");
        assertThrows(RuntimeException.class, () -> AgentExecutionReuseContract.validateManifest(manifest));
    }

    @Test void coverageAllowsEquivalentPathsButRequiresEveryOriginalPosition() {
        var results = List.<Map<String,Object>>of(
            Map.of("assertionId", "disabled", "originalStepNums", List.of(1,2), "status", "PASS", "actual", "禁止参与", "evidenceIds", List.of("e1")));
        assertDoesNotThrow(() -> AgentExecutionReuseContract.validateCoverage(results, 2));
        assertThrows(RuntimeException.class, () -> AgentExecutionReuseContract.validateCoverage(results, 3));
        assertThrows(RuntimeException.class, () -> AgentExecutionReuseContract.validateCoverage(List.of(
            Map.of("assertionId", "x", "originalStepNums", List.of(1), "status", "PASS", "actual", "ok")), 1));
    }

    @Test void unknownSideEffectCannotBecomeReplayableByCompaction() {
        var state = Map.<String,Object>of("actions", List.of(Map.of("operationKey", "submit-order", "status", "UNKNOWN", "sideEffect", true),Map.of("operationKey","prepared-order","status","PREPARED","sideEffect",true)));
        assertEquals(List.of("submit-order","prepared-order"), AgentExecutionReuseContract.pendingReconciliation(state));
    }
    @Test void partialCoverageNeverBecomesSuccessAndFailureTakesPrecedence() {
        assertEquals("ERROR",AgentExecutionReuseContract.caseResult(List.of("PASS","FAIL","BLOCKED")));
        assertEquals("BLOCKED",AgentExecutionReuseContract.caseResult(List.of("PASS","BLOCKED")));
        assertEquals("PENDING",AgentExecutionReuseContract.caseResult(List.of("PASS","NOT_EXECUTED")));
        assertEquals("SKIP",AgentExecutionReuseContract.caseResult(List.of("NOT_APPLICABLE")));
        assertEquals("SUCCESS",AgentExecutionReuseContract.caseResult(List.of("PASS","PASS")));
    }
}
