# MCP bug expected resolution time

Single update: native `metersphere.bug.update`, Node `update_bug`, existing POST `/api/agent/v1/bug/update`.
Batch: native `metersphere.bug.batch_update`, Node `batch_update_bugs`, parameter `updates` (1-100 update objects). Sequential execution stops at the first failure; earlier successes persist. Read current bug details before retrying.

`expectedResolveTime` is a nonnegative Unix timestamp in milliseconds. Omission preserves the current value; explicit null clears it. Existing user role, token project whitelist and resource ownership checks apply to each update. No new token scopes or database migration. Existing UI remains the date entry point.

Traceability: MCP schemas -> AgentBugUpdateRequest -> AgentBugWriteService.update -> BugEditRequest -> existing BugService persistence. Batch reuses the same update path.

Validation: git diff --check. Per user request, no build, test suite, container or deployment acceptance executed. Runtime integration remains unverified.
