package io.metersphere.agent.service;

import static org.junit.jupiter.api.Assertions.*;

import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.system.domain.AgentToken;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntFunction;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** R03/R07/R11: two callers already hold RR snapshots before waiting for the same run lock. */
@EnabledIfSystemProperty(named = "run.mysql", matches = "true")
class AgentRunConcurrentRequirementMySqlTests {
  AgentRunRequirementMySqlTests test;

  @BeforeEach
  void prepare(org.junit.jupiter.api.TestInfo info) throws Exception {
    test = new AgentRunRequirementMySqlTests();
    test.prepare();
    test.scenario = getClass().getSimpleName() + ":" + info.getDisplayName();
  }

  @AfterEach
  void cleanup() {
    test.cleanup();
  }

  List<String> race(IntFunction<String> action) throws Exception {
    var ready = new CountDownLatch(2);
    var go = new CountDownLatch(1);
    var pool = Executors.newFixedThreadPool(2);
    var jobs = new ArrayList<Future<String>>();
    try {
      for (int i = 0; i < 2; i++) {
        int index = i;
        jobs.add(
            pool.submit(
                () -> {
                  var token = new AgentToken();
                  token.setId("token");
                  token.setUserId("actor");
                  AgentTokenContext.set(token);
                  var outcome = new java.util.concurrent.atomic.AtomicReference<String>();
                  try {
                    return new TransactionTemplate(
                            new DataSourceTransactionManager(test.fixture.jdbc.getDataSource()))
                        .execute(
                            status -> {
                              assertEquals(
                                  "REPEATABLE-READ",
                                  test.fixture.jdbc.queryForObject(
                                      "SELECT @@transaction_isolation", String.class));
                              test.fixture.jdbc.queryForObject(
                                  "SELECT COUNT(*) FROM external_executor_event WHERE session_id=?",
                                  Long.class,
                                  test.id);
                              test.fixture.jdbc.queryForObject(
                                  "SELECT COUNT(*) FROM agent_run_lifecycle", Long.class);
                              ready.countDown();
                              try {
                                assertTrue(go.await(15, TimeUnit.SECONDS));
                              } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                throw new IllegalStateException(e);
                              }
                              String result = action.apply(index);
                              outcome.set(result);
                              return result;
                            });
                  } catch (org.springframework.transaction.UnexpectedRollbackException rollback) {
                    String value = outcome.get();
                    if (value != null
                        && (value.startsWith("ERROR:")
                            || Set.of("RUN_FINISHED", "RUN_VERSION_CONFLICT").contains(value)))
                      return value;
                    throw rollback;
                  } finally {
                    AgentTokenContext.clear();
                  }
                }));
      }
      assertTrue(ready.await(15, TimeUnit.SECONDS));
      go.countDown();
      var results = new ArrayList<String>();
      for (var job : jobs) results.add(job.get(30, TimeUnit.SECONDS));
      return results;
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void r07ConcurrentDistinctEventsBothSucceedWithDifferentSequences() throws Exception {
    int before = test.events();
    var outcomes =
        race(
            i -> {
              try {
                test.fixture.service.event(
                    "p", test.id, "parallel-" + i, "OBSERVATION", "CHECK", "NONE", "RUNNING");
                return "OK";
              } catch (RuntimeException failure) {
                return "ERROR:" + failure.getClass().getSimpleName();
              }
            });
    assertEquals(List.of("OK", "OK"), outcomes, "合法并发事件不得因旧快照分配相同序号而失败");
    assertEquals(before + 2, test.events());
    var sequences =
        test.fixture.jdbc.queryForList(
            "SELECT event_sequence FROM external_executor_event WHERE session_id=? ORDER BY"
                + " event_sequence",
            Long.class,
            test.id);
    assertEquals(List.of(1L, 2L, 3L), sequences);
  }

  @Test
  void r07ConcurrentSameEventRetryReturnsOneReceiptWithoutConflict() throws Exception {
    int before = test.events();
    var outcomes =
        race(
            i -> {
              try {
                test.fixture.service.event(
                    "p", test.id, "same-parallel-key", "OBSERVATION", "CHECK", "NONE", "RUNNING");
                return "OK";
              } catch (RuntimeException failure) {
                return "ERROR:" + failure.getClass().getSimpleName();
              }
            });
    assertEquals(List.of("OK", "OK"), outcomes);
    assertEquals(before + 1, test.events());
  }

  @Test
  void r03ConcurrentLostStartResponseReturnsTheSameRun() throws Exception {
    var outcomes =
        race(
            i -> {
              try {
                return (String)
                    test.runs
                        .start("p", "executor", "concurrent-assignment", "重复登记的同一任务")
                        .get("sessionId");
              } catch (RuntimeException failure) {
                return "ERROR:" + failure.getClass().getSimpleName();
              }
            });
    assertFalse(outcomes.getFirst().startsWith("ERROR:"), outcomes.toString());
    assertEquals(outcomes.getFirst(), outcomes.getLast());
    assertEquals(
        2,
        test.fixture.jdbc.queryForObject(
            "SELECT COUNT(*) FROM agent_run_lifecycle", Integer.class));
  }

  @Test
  void r11ConcurrentFinishRejectsSecondWriterWithBusinessConflictNotDatabaseFailure()
      throws Exception {
    test.execute(List.of("one"));
    Object revision = test.getRun().get("revision");
    var outcomes =
        race(
            i -> {
              try {
                test.runs.finish(
                    "p",
                    test.id,
                    "concurrent-finish-" + i,
                    Map.of(
                        "expectedRevision",
                        revision,
                        "outcome",
                        i == 0 ? "SUCCESS" : "FAILED",
                        "results",
                        List.of(test.result("one", i == 0 ? "PASS" : "FAIL")),
                        "retention",
                        "保留"));
                return "OK";
              } catch (BusinessGovernanceException conflict) {
                return conflict.code();
              } catch (RuntimeException failure) {
                return "ERROR:" + failure.getClass().getSimpleName();
              }
            });
    assertEquals(1, outcomes.stream().filter("OK"::equals).count());
    assertTrue(
        outcomes.stream()
            .allMatch(
                value -> Set.of("OK", "RUN_FINISHED", "RUN_VERSION_CONFLICT").contains(value)),
        outcomes.toString());
    assertEquals(
        1,
        test.fixture.jdbc.queryForObject(
            "SELECT COUNT(*) FROM external_executor_event WHERE session_id=? AND"
                + " event_type='COMPLETE'",
            Integer.class,
            test.id));
  }
}
