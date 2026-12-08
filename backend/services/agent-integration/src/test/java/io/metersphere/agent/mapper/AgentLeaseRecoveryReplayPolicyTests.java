package io.metersphere.agent.mapper;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentLeaseRecoveryReplayPolicyTests {
    private static final String SAFE_REQUEUE =
            "status = CASE WHEN status IN ('PREPARING_BROWSER', 'WAITING_LOGIN') "
                    + "AND attempt_count < max_attempts THEN 'QUEUED' ELSE 'FAILED' END";
    private static final String UNCERTAIN_ACTION =
            "WHEN status IN ('RUNNING', 'PAUSED', 'WAITING_HUMAN') THEN 'BLOCKED'";

    @Test
    void actionCapableLeaseLossCannotRequeueTask() throws Exception {
        assertActionCapableStatesStop(mappedSql("recoverExpiredTaskLease"));
        assertActionCapableStatesStop(mappedSql("releaseTaskLease"));
    }

    @Test
    void preActionLeaseLossStillRetriesWithinBudget() throws Exception {
        assertTrue(mappedSql("recoverExpiredTaskLease").contains(SAFE_REQUEUE));
        assertTrue(mappedSql("releaseTaskLease").contains(SAFE_REQUEUE));
    }

    private void assertActionCapableStatesStop(String sql) {
        assertTrue(sql.contains(UNCERTAIN_ACTION));
        assertTrue(sql.contains(SAFE_REQUEUE));
        assertTrue(sql.contains("ACTION_OUTCOME_UNCERTAIN"));
        assertFalse(sql.contains("CASE WHEN attempt_count < max_attempts THEN 'QUEUED'"));
    }

    private String mappedSql(String statement) throws Exception {
        String resource = "io/metersphere/agent/mapper/AgentExecutionMapper.xml";
        Configuration configuration = new Configuration();
        try (var input = getClass().getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(input);
            new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
        }
        return configuration.getMappedStatement(AgentExecutionMapper.class.getName() + "." + statement)
                .getBoundSql(Map.of("taskId", "task", "leaseId", "lease", "reason", "reason", "updateTime", 1L))
                .getSql().replaceAll("\\s+", " ").trim();
    }
}
