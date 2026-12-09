package io.metersphere.agent.service;

import java.util.*;

/** Read-only display semantics. An absent report is never evidence of success. */
public final class AgentRunPresentation {
  private AgentRunPresentation() {}

  public static Map<String, Object> summarize(Object input) {
    int passed = 0, failed = 0, unexecuted = 0;
    var effective = new ArrayList<Map<?, ?>>();
    var latest = new LinkedHashMap<String, Map<?, ?>>();
    if (input instanceof List<?> rows)
      for (Object item : rows)
        if (item instanceof Map<?, ?> row) {
          if (row.get("step_id") instanceof String step
              && row.get("attempt") instanceof Number attempt) {
            String key = String.valueOf(row.get("execution_id")) + ":" + step;
            var previous = latest.get(key);
            if (previous == null
                || attempt.longValue() > ((Number) previous.get("attempt")).longValue())
              latest.put(key, row);
          } else effective.add(row);
        }
    effective.addAll(latest.values());
    for (var row : effective) {
      String result =
          String.valueOf(row.containsKey("result") ? row.get("result") : row.get("status"));
      switch (result) {
        case "PASS", "SUCCESS", "PASSED" -> passed++;
        case "FAIL", "FAILED", "ERROR" -> failed++;
        default -> unexecuted++;
      }
    }
    return Map.of(
        "total",
        passed + failed + unexecuted,
        "passed",
        passed,
        "failed",
        failed,
        "notExecuted",
        unexecuted);
  }

  public static Map<String, Object> closure(Object phase, Object knowledge) {
    String state =
        knowledge instanceof Map<?, ?> k ? String.valueOf(k.get("state")) : "NOT_ASSESSED";
    return Map.of(
        "facts",
        "TERMINAL".equals(phase) ? "DONE" : "PENDING",
        "knowledge",
        state,
        "assessmentComplete",
        Set.of("NO_CHANGE", "CANDIDATE", "PUBLISHED").contains(state),
        "complete",
        "TERMINAL".equals(phase) && Set.of("NO_CHANGE", "PUBLISHED").contains(state));
  }
}
