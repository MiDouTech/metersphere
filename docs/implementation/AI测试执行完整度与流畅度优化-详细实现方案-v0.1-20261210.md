# AI 测试执行完整度与流畅度优化详细实现方案

> For agentic workers：实施时使用 `superpowers:executing-plans` 按任务执行。本文是实现方案草稿 v0.1，不表示代码已实现、测试已通过或整版文档已批准。不得将本文作为自行部署、合并上游或扩大权限的授权。

**Goal：**减少 Agent 无价值重复、局部停滞及过早停止，保证原始范围不丢失、场景能完整执行、阻塞可回补；执行器默认安静，不以大量提醒或跳过换取表面速度。

**Architecture：**复用现有运行生命周期、CAS 进度、命令和归档。新增结构化执行计划、低成本活动摘要及独立建议通道；建议在自然边界消费，不能中断业务操作。业务知识按固定版本按需读取，执行包在宿主侧组合和恢复。

**Tech Stack：**现有 Java 21 / Spring Boot / JdbcTemplate / MySQL，TypeScript / Node MCP 工具包，Vue 3 前端；不增加消息平台、模型服务或基础设施。

**Spec：**当前会话用户关于执行器定位、少打断、少无效跳过、完整执行、业务知识和执行包复用的要求；2026-12-10 明确将数据准备独立建设。本文同时保存该需求基线，实施者不必依赖聊天记忆。

## 1. 范围、基线与不可变约束

### 1.1 明确排除

测试数据准备与管理技能、数据生成工具、数据分配/占用/消耗管理、数据准备流程标准，均不在本方案内。不为其建表、接口、页面或技能。仅接收“前置条件是否满足”的执行观察，保存缺失条件、恢复位置及支持需求。

不修改业务测试预期，不自动把难测用例移出范围，不自动审核/发奖/补发，不实现新的浏览器驱动，不将建议当作安全权限控制。不继续 CDS、Kafka 或基础设施工作。

### 1.2 已核对实现基线

已读取独立工作区 `C:/Users/midoo/.codex/worktrees/fix-closure-artifact-20261209/metersphere`，HEAD 为 `7813f3f93503552f0dd2a334163154eb70fe2f93`。主工作区存在无关未提交改动；编写本文未修改它们。

实施前从自有仓库目标分支核对新差异并创建独立分支，不能直接将上述历史工作区覆盖主分支。以下现有文件指该基线；新文件和接口均明确标为“新增设计”。数据库迁移号在实施分支合并目标确认后分配，不能复用已存在编号。

| 已有能力 | 核对位置 | 本次处理 |
|---|---|---|
| 运行范围、终态、知识评估 | `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/AgentRunLifecycleService.java` | 保留；增加可选新协议的收尾核对 |
| CAS 进度、所有权、未知操作核对 | 同目录 `AgentExecutionProgressService.java` | 保留原始状态及权限；承载扩展快照 |
| 外部会话、人工纠正、APPLIED/FAILED 回应 | 同目录 `ExternalExecutorService.java` | 不改变人工指令语义，不滥用人工命令通道 |
| REST 入口 | `controller/ExternalExecutorController.java`、`controller/AgentExecutionProgressController.java` | 现有入口继续工作 |
| 原生 MCP Handler 自动注册 | `tool/AgentMcpToolRegistry.java`、`tool/functional/AgentExecutionProgressTools.java` | 按相同模式新增 Handler Bean |
| 可移植包与固定版本 | `service/AgentExecutionPackageService.java`、`tool/functional/AgentExecutionPackageTools.java` | 扩展可选契约，不替换旧包 |
| Node 心跳辅助 | `metersphere-mcp/src/runSession.ts` | 不因普通建议触发 AbortSignal |
| Node 包工具 | `metersphere-mcp/src/tools/executionPackages.ts` | 补齐与原生 schema 一致的参数 |
| 监控页面 | `frontend/src/views/execution/external-executors.vue` | 加非弹窗建议与覆盖摘要 |
| 包页面/API | `frontend/src/views/execution/reuse-packages.vue`、`frontend/src/api/modules/execution-reuse.ts` | 展示契约及验证状态 |

### 1.3 全局约束

1. 原始范围和验收预期不可由建议服务缩减；范围变化须有用户依据及审计记录。
2. 低效建议失败、超时或不可用时，业务继续。安全授权、原有所有权和未知副作用核对仍然有效。
3. 终态允许真实失败或外部阻塞；不得把任何失败或未执行包装成成功。
4. Token 关联当前用户角色，不增加需用户逐项配置的新 Scope；保留项目白名单、归属、资源权限和必要操作确认。
5. 建议不能替代人工指令、不能自动接管其他会话、不能修改已提交业务结果。
6. 不记录密码、Token、Cookie、完整私密 URL、ownerKey、leaseToken 或原始异常堆栈；采用白名单摘要。
7. Docker 镜像构建按用户约定不执行；代码编译、相关测试、应用启动健康检查及部署后验收仍需执行。

## 2. 需求追踪与验收依据

| 编号 | 要求 | 宿主/前端入口 | 后端实现 | 验收 |
|---|---|---|---|---|
| R1 | 范围、步骤及完整性持久化 | 宿主计划登记；监控覆盖摘要 | ExecutionPlanService | 缺步骤不能判完整；失败可完整执行 |
| R2 | 减少无价值重复而不打断有效工作 | 宿主活动摘要 | ActivityService + AdvicePolicy | 相同动作有新信息时不提醒 |
| R3 | 少量、可解释、可拒绝建议 | 自然边界消费；监控抽屉 | AdviceService | 去重、冷却、限流、过期、理由抑制 |
| R4 | 暂挂、继续独立工作与回补 | 宿主调度；待回补列表 | PlanService | 依赖未就绪不越过，条件满足后可恢复 |
| R5 | 阻止遗漏收尾 | 宿主 finalize；运行详情 | CompletionReview + Lifecycle | READY 项存在时不正常收尾；真实外部阻塞可收尾 |
| R6 | 知识帮助后半程和重复执行 | 宿主知识读取账本 | 现有 knowledge_get/upload | 固定版本命中，不反复整篇读取 |
| R7 | 执行包组合及局部恢复 | 宿主包编排；包详情 | 现有包服务扩展 | 输入输出传递、断言覆盖、未知副作用不重放 |
| R8 | 低干扰与可回退 | 观察/建议模式配置 | Policy + Metrics | 观察模式零建议；停用后原功能照常 |
| R9 | 诊断和准确报告 | 监控摘要、质量报告 | 事件、指标及安全错误映射 | 区分宿主声明与独立验证，未知值不填零 |

## 3. 具体执行协议：两种宿主能力

平台看不到通用 Agent 在其他工具里的全部行为，不能靠心跳推断重复读记忆，也不能读取模型隐藏推理。能力必须在登记时声明。

```ts
type HostCapabilities = {
  protocol: 'execution-flow.v1';
  activityCoverage: 'ACTION_SUMMARY' | 'BOUNDARY_ONLY';
  boundaryAdvice: boolean;
  durableResume: boolean;
  packageComposition: boolean;
};
```

- ACTION_SUMMARY：宿主有工具适配层，能聚合工具名、动作类别、目标指纹、状态变化及结果引用。
- BOUNDARY_ONLY：只有用例结束、阻塞、恢复和收尾摘要。禁用反复读文件/页面跳转规则；只分析范围和边界进展。
- 两者均只上报可公开摘要，不上传完整工具参数、账号、页面正文或用户私密路径。
- 宿主没有自动接入时显示“阶段上报；未接入逐动作观察”，不能宣称已自动识别全部低效行为。
- 新 Node 工具包提供显式辅助函数；不宣称导入辅助函数即可自动控制任意 Agent。技能说明必须与真实宿主能力一致。

推荐主循环：

```ts
while (!signal.aborted) {
  await reconcileUnknownOperations(); // 沿用已有回查，不重发业务写入
  const item = await selectNextReadyItem();
  if (!item) break;
  const result = await executeItem(item, signal);
  await persistItemResult(result); // 关键业务结果立即持久化
  await flushActivitySummary();   // 有界摘要，不产生用户消息
  await consumeAdviceAtBoundary();
  await recheckAffectedSuspensions(result.changedConditionRefs);
}
await reviewBeforeFinish();
```

上述辅助函数由后续任务的具体服务实现，不是用空函数冒充交付。`signal` 只承载用户停止、原有租约/身份失效等已存在中止语义，普通建议不得调用 abort。

## 4. 执行计划、状态与完成定义

### 4.1 新增类型

新增 `metersphere-mcp/src/executionFlowTypes.ts`，后端对应新增 DTO `ExecutionFlowRequest.java`；REST、原生 MCP 和 Node 使用相同枚举及限制。

```ts
type ItemState = 'PENDING' | 'READY' | 'RUNNING' | 'SUSPENDED' | 'COMPLETED' | 'EXCLUDED';
type Verdict = 'PASS' | 'FAIL' | 'BLOCKED' | 'NOT_APPLICABLE';
interface FlowStep {
  stepKey: string;             // 1..128，同用例内唯一，稳定身份
  required: boolean;
  expectedHash: string;        // SHA256，指向冻结原始预期，不以实际结果覆盖
  state: ItemState;
  verdict?: Verdict;
  resultRef?: string;          // 真实v2提交/步骤回执引用
  applicabilityReason?: string;
}
interface FlowItem {
  itemKey: string;             // 与原run.scope检查点一一对应
  caseId?: string;
  caseHash?: string;
  state: ItemState;
  dependencies: Array<{itemKey: string; conditionKey: string}>;
  steps: FlowStep[];
  suspensionId?: string;
  exclusionRef?: string;       // 用户明确范围变更的引用，不能只写“太难”
}
```

限制：每计划最多1000项、每项最多100步、累计最多10000步；分批写入且单次请求不超过128 KiB，单计划累计不超过4 MiB。任一限制先到即明确拒绝，不静默截断；较大任务拆成关联子运行，原范围保留在汇总中。最初版本采用单计划 revision CAS 和分页条目，不能把全部条目塞入现有200000字符进度 state。

### 4.2 状态迁移

- PENDING → READY：已观察前置条件满足。
- READY → RUNNING：宿主选择该项并持久化开始状态。
- RUNNING → COMPLETED：所有 required 步骤已取得 PASS/FAIL，或有充分适用性依据的 NOT_APPLICABLE；BLOCKED 不计完整。
- RUNNING/PENDING/READY → SUSPENDED：记录具体缺失条件和恢复位置；不能只填“耗时过长”。
- SUSPENDED → READY：收到条件变化后核对当前环境及业务状态，产生恢复观察；不由定时器盲目恢复。
- 任意非终态 → EXCLUDED：用户明确排除，保存依据；建议服务无权调用。
- COMPLETED 不直接回写；重测建立新 attempt，固定旧事实并关联前次。

失败与完整性是两个维度：必要步骤均检查后的 FAIL 可以计完整执行；由于业务失败导致其余必需检查无法进行时，不得计整条完整。平台分别展示 `completionState` 与 `verdict`。

### 4.3 依赖与调度函数

新增 `metersphere-mcp/src/executionPlanner.ts`：

```ts
selectNextReadyItem(plan: FlowPlan, conditions: ConditionIndex): FlowItem | undefined
findAffectedSuspensions(plan: FlowPlan, changedConditionRefs: string[]): FlowItem[]
reviewCompletion(plan: FlowPlan, now: number): CompletionReview
```

`selectNextReadyItem`：原用例顺序为默认稳定排序；只有依赖未满足或暂挂时选择其他独立 READY 项。不得为了速度优先选择容易项并长期饿死复杂项。校验 DAG 环，环存在时拒绝保存并返回涉及 itemKey。条件未知不能视为满足；上游失败不自动使全部后续项 EXCLUDED。

后端再次校验状态迁移、步骤身份和依赖。宿主选择顺序可由业务决定，平台不得为“看起来慢”强制换任务。

## 5. 活动摘要与无效重复判定

### 5.1 聚合输入

新增 `ExecutionActivityService.java` 和 `metersphere-mcp/src/executionActivity.ts`，宿主内存聚合最多50条或30秒，先到者触发后台 flush；用例边界立即 flush。心跳不等待摘要请求。

```ts
interface ActivitySummary {
  clientEventId: string;       // 同键重试正文必须一致
  sequence: number;           // 会话内单调递增；乱序可存但不用于实时判定
  itemKey: string;
  stepKey?: string;
  kind: 'READ_CONTEXT' | 'OBSERVE' | 'NAVIGATE' | 'ACT' | 'ASSERT' | 'WAIT';
  operationFingerprint: string; // 操作类别+脱敏目标+版本+目的哈希，不含私密URL
  informationFingerprint?: string;
  resultRefs: string[];       // 最多10项，验证当前来源归属
  progressKind: 'NONE' | 'NEW_INFORMATION' | 'BUSINESS_STATE' | 'ASSERTION' | 'DEPENDENCY';
  purpose: string;            // 1..500，为什么再次执行，非模型思维链
  waitUntil?: number;
  waitReason?: string;
  observedAt: number;         // 客户端时间，仅作参考
}
```

服务器补充 receivedAt、来源身份和验证级别 `HOST_DECLARED|RECEIPT_LINKED`。仅有宿主声称 NEW_INFORMATION 不等于平台独立验证。客户端时间偏差不影响冷却及有效性判断，时间判定以服务器接收时间为准。

### 5.2 初始策略（拟定实验默认，不是效果承诺）

新增纯函数类 `ExecutionAdvicePolicy.java`，通过注入 `Clock` 测试，禁止内部依赖浏览器或调用模型。

| 规则 | 同时满足的条件 | 不触发条件 | 建议 |
|---|---|---|---|
| 重复读取 | 同目标同版本同目的5次，窗口≥120秒，无新信息/进展 | 材料变化、独立复核目的变化、只有边界上报 | 复用既有结论，缺信息时限定补读范围 |
| 无效往返 | A/B脱敏目标往返≥3轮，窗口≥180秒，无新信息或断言 | 跨系统单号核对、不同断言、等待异步更新 | 固定当前目标，先完成一个检查点 |
| 同路失败 | 同操作同失败类别≥3次，无方法变化或新证据 | 有限重试预算内的显式暂态错误、每次结果有变化 | 换方法或说明外部条件；不直接建议跳过 |
| 局部停滞 | 当前项已有明确外部阻塞，另有独立READY项 | 合理验证阻塞、正在核对副作用 | 保存位置后继续独立项 |
| 遗漏收尾 | 收到显式 BEFORE_FINISH 且存在 READY/RUNNING/未核对未知操作 | 无可自行执行项且阻塞说明完整 | 列出待执行项，指导继续或如实阻塞收尾 |

计数只能形成候选信号。必须联合目的、版本、信息变化、显式等待、最近进展判断；信息不足只记观察，不发建议。

### 5.3 去重、冷却及抑制

初始 `mode=OBSERVE`，项目可切换 OFF/OBSERVE/ADVISE。配置由系统配置持久化与授权API管理，不接受宿主自行提高干预强度。

- 同 session + rule + item + operationFingerprint，仅一条有效建议。
- 一次边界最多返回一条建议；两条自动建议间隔≥10分钟，每小时最多3条。
- 同问题完成回应后冷却20分钟；实际新进展出现时旧建议作废，不立即因旧计数重发。
- `NECESSARY_WORK` 理由可将当前问题抑制到本步骤结束或30分钟，以先到者为准；目的或版本真正改变后使用新键。
- 建议10分钟过期；跨步骤、条件改变、运行结束后不再投递。
- BEFORE_FINISH 覆盖核对为同步业务校验，不消耗建议额度；缺项列表只返回一次稳定hash，内容未变不生成新消息。
- 冷却、上限和阈值必须进入策略版本，变更有审计记录。观察模式调参不改变历史判定结果。

核心算法：

```text
evaluate(window, plan, policy):
  if mode == OFF: return []
  signals = detectOnlySupportedSignals(window, hostCapabilities)
  signals = removeExpectedWaitsAndNewProgress(signals)
  persistObservations(signals)
  if mode == OBSERVE: return []
  eligible = removeExpiredSuppressedDuplicateAndRateLimited(signals)
  return highestConfidenceActionableSuggestion(eligible, maximum=1)
```

不能仅凭计时器发现“没进度”，就发送纠正或暂停运行。无上报意味着观察不足，不能等同于无价值行为。

## 6. 建议通道：与人工纠正分离

现有 `ExternalExecutorService.acknowledge` 只支持 APPLIED/FAILED，适用于人工指令。自动建议不能混入该通道，否则旧宿主可能将建议视为强制指令。新增独立 advice 表及工具，现有命令行为保持兼容。

新增 `ExecutionAdviceService.java`：

```java
Map<String,Object> listPending(String projectId, String sessionId, String boundaryId);
Map<String,Object> respond(String projectId, String sessionId, AdviceResponse request);
List<AdviceCandidate> evaluate(String projectId, String sessionId, long throughSequence);
void expireResolvedAdvice(String sessionId, FlowProgressDelta delta);
```

建议响应：`APPLIED | DEFERRED | DISMISSED`，附 `reasonCategory` 与最多500字理由。DISMISSED不处罚、不升级成错误、不影响测试结论。APPLIED表示宿主采纳建议，不表示问题已解决；另通过后续真实进展统计是否产生效果。

建议状态：`PENDING→APPLIED/DEFERRED/DISMISSED/EXPIRED/RESOLVED`。状态更新用 expectedRevision；相同requestId同体幂等，不同体409。过期建议不再要求回应。不能覆盖其他Actor的回应。

宿主自然边界：用例结束、明确阻塞、恢复前、准备收尾。普通工具调用前后只收集摘要，不拉取建议、不追加用户消息、不切换页面去看监控。建议服务请求后台限时2秒，失败写安全本地待同步摘要并继续；不能阻塞正常业务。

## 7. 接口与函数清单（全部为新增设计，非现网宣称）

根路径 `/{api/}ai/execution-flow`（与现有双路径Controller模式一致）。首期只支持 EXTERNAL_SESSION；TASK保持现有执行流程，不冒称已覆盖。TASK接入列为兼容扩展，必须使用原任务租约再单独验收。

| REST | 原生/Node MCP工具 | 请求与响应 |
|---|---|---|
| POST `/plans` | `metersphere.execution_flow.plan_save` | projectId/sessionId/requestId/expectedRevision/items；返回planId/revision/scopeHash |
| GET `/{sessionId}/plan` | `...plan_get` | projectId/cursor/size≤100；返回items/nextCursor/hasMore/revision |
| POST `/{sessionId}/transitions` | `...transition` | requestId/expectedRevision/itemKey/from/to/stepResults/suspension或exclusionRef；返回revision |
| POST `/{sessionId}/activity` | `...activity_append` | requestId/events≤50；返回acceptedSequences/duplicateSequences/throughSequence |
| POST `/{sessionId}/boundaries` | `...boundary` | requestId/boundaryId/kind/itemKey/progressRevision；返回一条或零条建议及review摘要 |
| GET `/{sessionId}/advice` | `...advice_list` | projectId/cursor/size≤100；读历史元数据，不触发规则重算 |
| POST `/{sessionId}/advice/{id}/response` | `...advice_respond` | requestId/expectedRevision/outcome/reasonCategory/reason；返回revision/status |
| POST `/{sessionId}/completion-review` | `...completion_review` | requestId/planRevision；返回ready/running/suspended/unknownOperations/reviewHash/canFinish |
| GET `/{sessionId}/metrics` | `...metrics_get` | projectId；返回口径、观察覆盖、计数和未知项 |
| GET `/policy`；PUT `/policy` | Web管理，不向宿主暴露策略写工具 | 项目权限、revision、mode、固定允许范围的阈值；返回策略版本 |

写工具均验证会话当前身份、项目归属及 `AI_EXECUTION:RUN` 权限，读工具沿用 `AI_EXECUTION:READ`；项目策略写入复用 `PermissionConstants.AI_EXECUTION_ADMIN`（`AI_EXECUTION:ADMIN`），通过现有 `AgentExecutionReuseAccess.authorize(projectId,true,"AI_EXECUTION:ADMIN","EXECUTION_WRITE")` 校验项目权限，前端用相同权限控制入口，不创造Token Scope。原生Handler的历史scope注解只作兼容说明，不能成为新增拒绝条件。

新增 `controller/ExecutionFlowController.java`、`dto/ExecutionFlowRequest.java`、`tool/functional/ExecutionFlowTools.java`，实际校验放service，不能只依赖前端或MCP schema。工具通过现有 Handler Bean 注入自动注册；修改 `AgentMcpBundleService.java` 接入说明。

Node新增 `src/tools/executionFlow.ts`，在 `metersphere-mcp/src/index.ts` 按现有数组注册方式加入；需核对项目具体注册段后修改，不新建不存在的 tools/index.ts。原生 schema 与Zod严格一致，未知字段拒绝，稳定requestId限128字符。

### 7.1 完成核对与原FINISH兼容

新协议会话登记 `flowProtocol=execution-flow.v1`。原有客户端未登记时保持原FINISH语义，不批量重评历史记录。

新协议 FINISH data 增加 `flowPlanRevision` 与 `completionReviewHash`（同步修改原生run action schema和Node managedExecution工具）。服务器在同一事务锁住运行与计划重算，而不是相信宿主 canFinish：

1. 所有原run.scope都有对应计划项；用户排除仍保留原scope，映射NOT_EXECUTED及依据。
2. READY/RUNNING、没有说明的PENDING、未核对未知副作用存在时，返回 `FLOW_REMAINING_WORK`，列出有界itemKey及下一步。
3. 只有真实外部条件受阻且说明完整、无独立可执行工作时，可按原FAILED或BLOCKED实际结果收尾；不得要求无期限等待。
4. 用户明确停止沿用原CANCELED，不因完整性校验阻止用户停止；保留未完成项，不伪造排除或通过。
5. 外部条件随后满足：TERMINAL运行保持不可变，通过 existing previousSessionId 建立补测运行，只登记剩余项，同时记录原始总范围与补测关系。

`reviewHash=SHA256(planRevision + scopeHash + unknownOperationsHash + policyVersion)`。过期hash返回 `FLOW_REVIEW_STALE`，重读一次并重算，不反复提示用户。完成核对属于收尾边界，不在执行中持续弹窗。

### 7.2 统一错误与诊断

复用现有安全错误映射；新增分类 `FLOW_VERSION_CONFLICT`、`FLOW_DEPENDENCY_CYCLE`、`FLOW_TRANSITION_INVALID`、`FLOW_REMAINING_WORK`、`FLOW_REVIEW_STALE`、`FLOW_ADVICE_EXPIRED`、`FLOW_PAYLOAD_TOO_LARGE`。HTTP使用项目原响应包装；业务错误载荷保持 `code/message/details?/traceId?`，MCP按原JSON-RPC包装同一安全内容。

日志白名单：traceId、projectId、sessionId、requestId、stage、ruleId、policyVersion、throughSequence、errorCategory、rootCauseType、经校验SQLState/errorCode、duration。禁止打印事件原文和异常原始消息。建议失败不改变业务结论，事件写入失败不伪报accepted。

## 8. 持久化与并发实现

新增 `ExecutionFlowRepository.java`（JdbcTemplate）集中SQL，服务方法事务化。表名以下为确定设计；迁移文件为 `V3.7.2_<合并时下一个空闲号>__execution_flow_guidance.sql`，实施开始分配真实数字并替换本文中的模板，不能把模板文件名提交给Flyway。

| 表 | 主要字段 | 键与限制 |
|---|---|---|
| `agent_execution_flow_plan` | id/project_id/session_id/revision/scope_hash/protocol/capabilities_json/create_time/update_time | UNIQUE(project_id,session_id) |
| `agent_execution_flow_item` | plan_id/item_key/state/attempt/payload_json/update_time | PK(plan_id,item_key)；INDEX(plan_id,state,item_key) |
| `agent_execution_activity` | id/session_id/client_event_id/sequence/received_at/payload_hash/payload_json/observation_level | UNIQUE(session_id,client_event_id)；UNIQUE(session_id,sequence) |
| `agent_execution_advice` | id/session_id/dedupe_key/rule_id/policy_version/status/revision/through_sequence/payload_json/expire_time/create_time/responded_at | INDEX(session_id,status,expire_time) |
| `agent_execution_flow_receipt` | project_id/actor_id/operation/request_id/request_hash/result_json/create_time | UNIQUE(project_id,actor_id,operation,request_id) |
| `agent_execution_flow_policy` | project_id/revision/mode/policy_json/actor_id/update_time | PK(project_id) |

SQL字段规范：ID/来源64字符、requestId128、itemKey128、hash64、time为BIGINT毫秒；JSON使用与项目同库兼容的LONGTEXT存储并在Java严格校验。具体列均NOT NULL，只有responded_at允许NULL。枚举在服务校验，DB索引不承载状态机。迁移无外部网络访问，不填测试凭据，不回写历史业务状态。

并发锁顺序固定：会话→计划→条目→建议；保持与现有生命周期互斥，不先锁建议再锁会话。scope锁定与FINISH应在同事务。自动建议去重通过锁会话后查询有效dedupeKey并插入，不能只靠内存去重。重试先查receipt并校验同体，不重复追加活动。

`plan_save` 首次允许分批构建DRAFT，完成后一次 `seal=true` 校验scope完整及无依赖环；seal后不允许覆盖步骤预期及删项。新增request字段seal与items同schema管理。迁移/服务至少覆盖空计划、分页中断、CAS冲突、跨来源引用和状态终态只读。

原 `AgentExecutionProgressService` state新增可选 `executionFlow:{planId,revision,currentItemKey,nextStep,lastBoundaryId,unknownOperationRefs,knowledgeLedgerRef}`；state仅保存摘要，原字段和所有权保持不变。追加专门校验，不删除未知旧字段；禁止绕过PREPARED/UNKNOWN核对边界。

## 9. 业务资产按需读取与阶段复用

不新增“知识记忆数据库”。宿主新增 `metersphere-mcp/src/knowledgeReadLedger.ts`，账本摘要进入现有 progress state；正文可作本地临时缓存，MSP仍是持久来源。

```ts
interface KnowledgeReadEntry {
  assetId: string; versionId: string; operationKeys: string[];
  contentHash: string; purpose: string; readAt: number;
}
shouldReadKnowledge(ledger, request): 'CACHE' | 'FETCH_FIXED_VERSION' | 'CHECK_CURRENT_METADATA'
```

规则：同asset+version+operation+purpose已有正文且哈希一致则复用；缓存失效只补读所需分支。首次进入、显式上下文纠正、版本变化或确有知识冲突时才补读。恢复时先读进度摘要，再按缺口补读。只固定旧版本不能宣称已经检查当前适用性；需要当前版本时仅查元数据，变更不静默切换执行依据。

已有模块只返回全文时，一次获取后宿主选择分支，不为了低流量虚构后端分支接口。新增分支读取优化不是本方案硬依赖。

阶段沉淀沿用 source真实连接→先存执行事实→schema3 upload→固定版本回读流程；仅在稳定流程明确且自然边界合适时进行，不要求每用例结束都发布。后续运行只有实际读取并使用的知识才写knowledgeRefs；不倒填原始运行。不得把发布成功当作用例通过。

## 10. 执行包组合与恢复的具体实现

### 10.1 向后兼容契约

现有 `execution-package.v1` 和发布验证门槛保持不变，在manifest增加可选 `compositionContract`。旧包缺该字段仍可单包执行，不自动推断其输入输出和副作用。

```json
{
  "compositionContract": {
    "version": "1.0",
    "inputSchema": {"type":"object","properties":{"activityRef":{"type":"string"}},"required":["activityRef"],"additionalProperties":false},
    "outputSchema": {"type":"object","properties":{"matched":{"type":"boolean"}},"required":["matched"],"additionalProperties":false},
    "effects": "READ_ONLY",
    "resume": "REEXECUTE_READ_ONLY",
    "checkpointKeys": ["query-complete"],
    "coveredAssertionKeys": ["activity-query-match"]
  }
}
```

枚举：effects=`READ_ONLY|BUSINESS_WRITE`；resume=`REEXECUTE_READ_ONLY|RECONCILE_REQUIRED|MANUAL`。BUSINESS_WRITE不能选择REEXECUTE_READ_ONLY。JSON Schema首期只支持object/array/string/number/integer/boolean、properties、required、additionalProperties、items、enum及长度/数值上下界；不支持远程$ref、正则和自定义可执行校验。后端/宿主各自验证同一受限子集，拒绝未知关键字，不增加在线schema下载。

新增 `metersphere-mcp/src/packageComposition.ts`：

```ts
validateComposition(manifest: Composition, packages: FixedPackageIndex): ValidationIssue[]
resolveBindings(node: CompositionNode, outputs: OutputIndex): Record<string, unknown>
runComposition(context: CompositionContext, signal: AbortSignal): Promise<CompositionResult>
```

CompositionNode固定 `nodeKey/versionId/bundleHash/dependsOn/inputBindings/assertionKeys`，每组合≤100节点。映射只允许固定输入或前序节点输出JSON Pointer；禁止eval、字符串脚本及任意网络取值。原始用例assertionKeys全部覆盖才允许认为组合足够执行该场景；“声明覆盖”只是静态检查，最终仍需真实断言和证据。

下载每个固定版本，按实际chunk循环读取至eof，核对总大小/整包SHA256/声明入口；支持复用经过校验的内容缓存但使用前重新授权。当前Node download缺expectedHash时与原生schema核对补齐，不能只改一端。涉及待测环境URL通过本轮配置和授权边界校验，不把测试域固定写进通用包。

### 10.2 编排及未知结果

组合由宿主顺序或依赖调度执行，不在MSP服务端执行上传脚本；不新增不受控远程代码运行入口。包代码复用现有授权执行宿主，入口协议新增 `run(context, input, signal)`，旧`run`签名单独适配并标为legacy-single-package，不自动拼装。

副作用节点先保存operationKey/PREPARED，再调用一次；明确成功后保存CONFIRMED和输出引用。超时为UNKNOWN，阻止依赖该输出的节点；通过该业务原有查询核对，绝不靠换requestId重试。MANUAL节点不得自动恢复。每节点结束保存plan/progress，恢复从最后确认边界继续。

组合整体维护原始场景预期，不以“包已运行”替代每项断言；局部失败仍可执行的独立检查继续，因依赖阻塞的步骤明确保留。包输出可能含业务敏感值，按白名单保存标识/引用，不持久化登录态。

后端修改 `AgentExecutionPackageService.candidateSave` 及bundle校验路径，验证可选契约；包详情返回该契约。保留现有固定版本、真实成功验证运行、v2提交及发布权限要求。

## 11. 前端怎么改

新增 `frontend/src/api/modules/execution-flow.ts`，提供plan/metrics/advice/policy/completionReview对应函数与类型；复用MSR、统一错误映射和权限工具。

新增 `frontend/src/views/execution/components/ExecutionFlowSummary.vue` 和 `ExecutionAdviceList.vue`，由现有 `external-executors.vue` 抽屉加载，不新增一级菜单。

- 摘要：原始范围、完整执行、失败、暂挂、用户排除、当前步骤、最近进展、宿主观察覆盖。
- 建议：默认折叠历史；显示原因、具体下一步、状态、处理理由及后续进展；不弹窗、不自动聚焦、不强制切页。
- 当前宿主未接入时展示“仅阶段上报，无法评估逐动作重复”，不展示误导性的0次重复。
- 自动建议与人工纠正分栏显示；人工指令语义不变。
- 项目策略面板显示OFF/OBSERVE/ADVISE、revision和只读限流参数；有现有配置管理权限者才能改模式，CAS冲突后提示刷新，不静默覆盖。
- 加载期间不清空已展示数据；切换会话取消旧请求或用requestGeneration忽略迟到结果；抽屉关闭停止新增轮询。
- 复用现有刷新周期，不增加每秒轮询。摘要可10秒合并刷新，页面隐藏暂停；项目切换清理缓存。服务不可用显示安全错误及重试入口，不影响原有人工纠正区域。
- loading/empty/success/validation-error/permission-denied/network-error/server-error均有明确状态，不向用户展示堆栈。

修改包页面 `reuse-packages.vue` 展示输入输出契约、effects/resume、验证运行和是否支持组合。首期组合从宿主结构化清单执行，不新增拖拽编辑器，也不宣称已有图形化拼装。

修改运行页面 `runs.vue` 的现有详情区域展示补测关联与两种口径；列表维持操作在上、条目在下的现有结构，不为指标重做整套布局。

## 12. 技能与接入文档的具体内容

本机技能为外部部署产物，不靠修改一台电脑宣称所有Agent已升级。先在仓库新增 `docs/agent-guides/execution-flow-v1.md` 维护规范，审查后同步相关技能文件，并记录版本/hash和同步目标。

| 目标 | 写入内容 |
|---|---|
| `C:/Users/midoo/.codex/skills/agent-test-assistant/SKILL.md` | 原始范围、必要步骤、失败与完整性分开；阻塞保存后继续独立项；交付前回补 |
| `.../msp-business-asset-management/references/execution-lifecycle.md` | 声明宿主能力；自然边界取建议；普通建议不abort；新协议completion_review |
| `.../msp-business-asset-management/references/execution-reuse.md` | 固定包契约、拼装、结果未知先回查；不把单包成功当场景完成 |
| `.../web-test-cache-first/SKILL.md`、`.../visual-ui-testing/SKILL.md` | 引用共享执行规范，避免复制多份阈值；按目的观察，已有信息足够时继续操作 |
| `metersphere-mcp/README.md`、`AgentMcpBundleService.java` | 实际接入方式、工具发现、旧客户端降级、协议覆盖及未接入限制 |

建议规范原文：

> 开始执行后保存原始范围和必要步骤。已有信息足以继续时，不重复全量读取记忆或技能。需要复核时说明复核目的，不因工具调用次数主动缩减测试。局部阻塞保存具体证据和恢复位置，继续不依赖该条件的工作，并在相关阶段结束及交付前检查回补。只有明确外部条件仍缺失且其余独立工作已执行时，才以真实阻塞结束。执行器建议在自然边界读取，可说明必要性后拒绝或延后；普通建议不改变业务预期、不自动跳过、不重复业务写入。

不新增数据准备技能，不要求每一步额外汇报，不修改用户已有权限及浏览器工具使用规则。技能不内嵌策略数值，数值由带版本的服务器策略管理。

## 13. 指标、观察与对照验收

`ExecutionFlowMetricsService.java` 从计划、结果和活动聚合，返回原始分子分母及来源，不能只返回一个“效率分”。

- 完整执行率：required步骤均实际检查的项数 / 用户确认应执行项数。BLOCKED仍在分母；明确用户排除单独列数并保留原始总数。
- 可执行项完成率：已确认就绪项中的完整执行比例，作为补充，不替代原始范围口径。
- 暂挂回补：区分条件已满足/尚未满足；不能把外部条件不满足误算宿主不恢复。
- 建议采纳率与实际推进分开：APPLIED后完成步骤/形成真实证据才记录推进；仅有口头接受不算有效。
- 不必要介入由人工/独立复核标注，不能由规则自己标自己正确。
- “无效耗时”没有独立标签时只称疑似重复时长；观察覆盖不足返回UNKNOWN，不报0。
- 准确率只有在独立复核样本上计算，并披露样本与选择方法；通过率不等于准确率。
- 总耗时按可比范围、数据条件和宿主能力分组；不把准备、网络等待、知识发布等耗时混为无效行为。

对照至少包含重复读记忆、无信息页面往返、合理独立取证、正常长等待、暂态失败、局部阻塞可继续、依赖未就绪、未知补发回执、收尾漏项、真实外部阻塞收尾10类轨迹。每类至少3组，共≥30组，先离线回放，再测试环境真实链路。

初始放行门槛：黄金轨迹正常有效工作不产生建议；每边界最多1条、冷却/限流严格通过；可独立执行项无遗漏；阻塞不被自动排除；用户停止立即生效；未知业务写入0次自动重放。真实对照出现完整执行下降、明显重复提醒或不当跳过，立即退回OBSERVE分析，不能仅凭耗时下降放行。真实速度改善不预先承诺百分比。

## 14. 实施任务与具体测试

以下任务依赖顺序为T1→T2→T3→T4；T5/T6建立在T1/T2之后，T7整体验收。每项先写失败测试，再实现、通过测试、自查差异；不在计划阶段提交代码。

### T1：计划、状态和完成核对

新增：`ExecutionFlowRequest.java`、`ExecutionFlowRepository.java`、`ExecutionPlanService.java`、`ExecutionCompletionReviewService.java`，位于上述agent包dto/service；新迁移。修改：`AgentRunLifecycleService.java`、`AgentExecutionProgressService.java`。

关键签名：`savePlan(PlanSaveRequest)`、`transition(TransitionRequest)`、`review(String projectId,String sessionId)`、`validateFinish(String projectId,String sessionId,Map<String,Object> data)`。

- [ ] 新增 `ExecutionPlanServiceTests.java`：依赖环拒绝；缺必需步骤不能COMPLETED；FAIL但全部检查可完整；BLOCKED不完整；未授权排除拒绝。
- [ ] 新增 `ExecutionFlowMySqlTests.java`：双写CAS仅一条成功；同键同体重放不重复；同键异体冲突；跨项目拒绝；seal分页完整；FINISH与transition并发不丢项。
- [ ] 实现服务/迁移，再扩展新协议FINISH；旧 `AgentRunLifecycleTests.java` 全部保持原行为。
- [ ] 验证真实外部阻塞可终止；READY存在时继续；用户CANCELED不被拦截；补测previousSessionId指向真实可访问运行。

### T2：摘要与只观察策略

新增：`ExecutionActivityService.java`、`ExecutionAdvicePolicy.java`、`ExecutionFlowMetricsService.java`。不对宿主发送任何建议。

- [ ] 新增 `ExecutionAdvicePolicyTests.java`，固定Clock：相同读取5次且120秒无变化形成观察；第4次不形成；版本/目的改变、有新信息、边界宿主和合法等待不形成重复观察。
- [ ] 加入≥30组脱敏轨迹fixtures，逐条写出预期规则与无建议断言，不拿实现输出反向生成黄金答案。
- [ ] 活动乱序存储但不错误提升实时窗口；50条/128KiB上限；秘密输入拒绝；仅宿主声明时指标不冒称独立确认。

### T3：建议与宿主接入

新增：`ExecutionAdviceService.java`、`ExecutionFlowController.java`、`ExecutionFlowTools.java`；Node `executionFlowTypes.ts`、`executionPlanner.ts`、`executionActivity.ts`、`executionFlowHost.ts`、`tools/executionFlow.ts`。修改Node工具注册和原生run schema。

关键宿主接口：`createExecutionFlowHost(client, identity, capabilities)` 返回 `recordActivity()`、`boundary()`、`suspend()`、`resume()`、`reviewBeforeFinish()`；只有这些明确入口承担上报，不全局劫持工具。

- [ ] Java `ExecutionAdviceServiceTests.java`：去重、10分钟间隔、每小时3条、20分钟冷却、合理工作抑制、过期、并发领取和模式关闭。
- [ ] Node `test/executionFlowHost.test.mjs`：仅自然边界拉建议；超时继续；不abort业务；保留人工commands；相同requestId用于网络重试。
- [ ] Node `test/executionPlanner.test.mjs`：局部暂挂后选择独立项；依赖未满足不执行；无READY进入回补检查；复杂项不会因优先级被永久饿死。
- [ ] REST/原生/Node schema契约测试同时覆盖所有新增字段和枚举；新的READ/RUN能力对已有有效Token正常使用。

### T4：页面与配置

新增API及两个组件，修改现有监控/运行/包详情。保留旧页面已有能力。

- [ ] 新增 `frontend/e2e/execution-flow.spec.ts`：不弹窗、无自动跳页；模式显示；无权限不能写策略；请求迟到不串会话；断网提示重试；空态；关闭抽屉停止请求。
- [ ] 观察模式0建议；原人工纠正仍能APPLIED/FAILED；正文和技术异常安全展示；键盘可访问。
- [ ] 业务继续执行时建议请求失败不影响执行；反复刷新不生成新建议。

### T5：知识账本与技能同步

新增 `knowledgeReadLedger.ts`、`test/knowledgeReadLedger.test.mjs`、共享guide，按第12节同步技能。

- [ ] 固定版本命中不再次取全文；目的或版本变化按缺口补读；权限撤销后不能凭本地缓存跨用户继续使用。
- [ ] 缓存缺正文时重新取固定版本；实例值不写knowledge正文；原始运行不事后倒填引用。
- [ ] 记录仓库guide及本机技能hash/版本；同步失败如实报告，不能声称所有执行者已更新。

### T6：包契约、组合及恢复

修改现有包服务/工具/API，新增 `packageComposition.ts`、`test/packageComposition.test.mjs`、后端 `ExecutionPackageCompositionTests.java`。

- [ ] 旧包可用；旧包无契约不能自动拼装；不支持JSON Schema关键字拒绝；未知字段、跨项目包、哈希错误拒绝。
- [ ] 输出按JSON Pointer传到后续输入；缺输出暂停依赖项；独立节点仍可执行；DAG环和断言遗漏拒绝。
- [ ] 两节点组合真实执行；中途断开后从确认节点恢复；模拟写操作响应丢失，记录UNKNOWN且不重放，核对后继续。
- [ ] 真实成功验证会话和原发布条件仍生效；声明覆盖不能冒充真实执行证据。

### T7：对照验收、审查与交付

- [ ] 离线轨迹OFF/OBSERVE/ADVISE对照；记录预期与实际、误介入和遗漏。
- [ ] 测试环境真实场景对照，至少覆盖自然执行、局部外部阻塞、未知回执恢复、收尾遗漏、组合复用及知识复用。
- [ ] 故障注入：建议服务超时、重复事件、DB冲突、乱序、断网、旧宿主、身份变化；证明降级不重复业务动作、不隐藏失败。
- [ ] 完整实现后按项目约定提交独立审查；差异变化重新审查。自有分支合并及上游PR按既有授权流程执行，不自行合并上游。
- [ ] 用户明确通知部署后才进行正式部署验收；按实际回执报告，不将本地通过写成线上完成。

## 15. 验证命令与运行方式

以下为实施时必须执行的命令，不是本次已运行的验证。项目根目录使用实际独立分支。Maven测试类名中新增类在实现后才存在。

```powershell
# 后端单测和相关回归，根目录执行
mvn -pl backend/services/agent-integration -am test -Dtest=ExecutionPlanServiceTests,ExecutionAdvicePolicyTests,ExecutionAdviceServiceTests,ExecutionPackageCompositionTests,AgentRunLifecycleTests,AgentExecutionProgressServiceTests,AgentExecutionPackageServiceTests -Dsurefire.failIfNoSpecifiedTests=false
# MySQL集成测试：启用现有测试约定所需环境后执行；必须确认输出Tests run > 0，无Skipped冒充通过
mvn -pl backend/services/agent-integration -am test -Drun.mysql=true -Dtest=ExecutionFlowMySqlTests -Dsurefire.failIfNoSpecifiedTests=false
# 后端打包
mvn -pl backend/app -am package -DskipTests
```

在 `metersphere-mcp` 目录：`npm test`、`npm run build`。

在 `frontend` 目录：`npm run type:check`、`npx eslint src/api/modules/execution-flow.ts src/views/execution/external-executors.vue src/views/execution/components/ExecutionFlowSummary.vue src/views/execution/components/ExecutionAdviceList.vue src/views/execution/runs.vue src/views/execution/reuse-packages.vue`、`npm run build`、`npx playwright test e2e/execution-flow.spec.ts`。不运行带--fix的全仓lint改变无关文件。

迁移验证：在隔离测试库使用应用现有Flyway启动流程，从目标发布版本迁移到新版本，再次启动确认无重复执行；执行上述MySQL集成测试验证字段、索引、事务与真实回执。现有 `AgentRunLifecycleMySqlTests.java` 由 `-Drun.mysql=true` 激活，使用127.0.0.1:13336隔离MySQL和每次随机新建测试库；新测试类沿用其环境约定，不连接业务库，结束删除本测试创建的库。不得将旧测试夹具中的空密码连接配置推广到实际环境，新增测试如使用专用认证仅从测试配置读取，日志不打印。缺失环境时明确失败或skip原因，报告中列未执行，不静默回退内存Mock。

启动与健康检查：沿用测试环境已有应用/容器启动方式，不重写基础设施。新增环境变量 `MSP_TEST_BASE_URL`（任务专用变量，不含凭据）后执行 `Invoke-WebRequest "$env:MSP_TEST_BASE_URL/actuator/health"`；若现有部署健康入口不同，以已有部署配置中实际路径替换并写入验收记录，401不等于健康通过。登录后通过真实UI运行上述端到端场景。

Docker镜像构建：按用户要求不执行。没有本地/测试库、应用或部署条件时，准确记录未执行项及风险；不能将命令列在文档中视为已验证。

## 16. 发布、兼容和回退

1. DB只增不删，默认OBSERVE；先部署后端和只读展示，再发布Node宿主与技能。旧客户端继续原流程。
2. 新协议能力发现失败时使用原协议，明确缺少逐动作观察和完整性新校验，不循环重试工具发现。
3. 建议对业务无强制中止权。切回OBSERVE/OFF立即停止投递自动建议；不影响心跳、原命令、计划、结果和历史证据。
4. 包composition字段可选，未升级宿主按旧单包能力运行；不能忽略不认识的副作用契约后自动组合。
5. 不删除已有知识或包版本；回退应用前确认新表保留且旧代码忽略，不回滚真实业务操作。

## 17. 本文自查与交付状态

| 用户完整要求 | 本文落点 |
|---|---|
| 数据准备独立，不纳入建设 | 1.1、4、6，只保留条件观察和阻塞回补 |
| 保证完整执行，不提前停止 | 4、7.1、13、T1/T3/T7 |
| 执行器纠正无价值行为 | 3、5、6，区分实际宿主覆盖 |
| 避免频繁打断、频繁跳过 | 默认OBSERVE、自然边界、冷却/限流/抑制、禁止自动排除 |
| 业务资产帮助重复及后半程 | 9、12、T5 |
| 执行包低耦合、拼装及复用 | 10、T6 |
| 怎么做、改哪里、接口/函数怎么写 | 4—12及T1—T7的确定文件、类型、签名、算法与校验 |
| 配套验证、准确效果评价 | 13—16，质量与速度分开，独立复核准确率 |

本次实际完成的是方案文档。已读取并核对上述基线代码、接口和测试命令配置；未修改产品代码、数据库、技能或线上环境，未执行本文拟定测试。本文不声称已改善执行效率，也不承诺尚未验证的宿主自动纠偏能力。

## 附录 A：迁移 SQL 的完整建表正文

以下正文随T1放入正式分配编号的迁移文件。VARCHAR使用ASCII业务标识；正文LONGTEXT由应用按UTF-8校验。沿用项目目标库默认字符集，不修改全库编码。初次迁移用CREATE TABLE而非IF NOT EXISTS，避免旧表结构不符被静默忽略；Flyway负责一次性执行。

```sql
CREATE TABLE agent_execution_flow_plan (
  id VARCHAR(64) NOT NULL,
  project_id VARCHAR(64) NOT NULL,
  session_id VARCHAR(64) NOT NULL,
  revision INT NOT NULL DEFAULT 0,
  scope_hash VARCHAR(64) NOT NULL,
  protocol VARCHAR(32) NOT NULL,
  capabilities_json LONGTEXT NOT NULL,
  sealed TINYINT NOT NULL DEFAULT 0,
  create_time BIGINT NOT NULL,
  update_time BIGINT NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_flow_plan_source (project_id, session_id)
);

CREATE TABLE agent_execution_flow_item (
  plan_id VARCHAR(64) NOT NULL,
  item_key VARCHAR(128) NOT NULL,
  state VARCHAR(24) NOT NULL,
  attempt INT NOT NULL DEFAULT 1,
  payload_json LONGTEXT NOT NULL,
  update_time BIGINT NOT NULL,
  PRIMARY KEY (plan_id, item_key),
  KEY idx_flow_item_state (plan_id, state, item_key)
);

CREATE TABLE agent_execution_activity (
  id VARCHAR(64) NOT NULL,
  session_id VARCHAR(64) NOT NULL,
  client_event_id VARCHAR(128) NOT NULL,
  sequence BIGINT NOT NULL,
  received_at BIGINT NOT NULL,
  payload_hash VARCHAR(64) NOT NULL,
  payload_json LONGTEXT NOT NULL,
  observation_level VARCHAR(24) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_flow_activity_event (session_id, client_event_id),
  UNIQUE KEY uk_flow_activity_sequence (session_id, sequence),
  KEY idx_flow_activity_time (session_id, received_at)
);

CREATE TABLE agent_execution_advice (
  id VARCHAR(64) NOT NULL,
  session_id VARCHAR(64) NOT NULL,
  dedupe_key VARCHAR(64) NOT NULL,
  rule_id VARCHAR(64) NOT NULL,
  policy_version VARCHAR(64) NOT NULL,
  status VARCHAR(24) NOT NULL,
  revision INT NOT NULL DEFAULT 1,
  through_sequence BIGINT NOT NULL,
  payload_json LONGTEXT NOT NULL,
  expire_time BIGINT NOT NULL,
  create_time BIGINT NOT NULL,
  responded_at BIGINT NULL,
  PRIMARY KEY (id),
  KEY idx_flow_advice_pending (session_id, status, expire_time),
  KEY idx_flow_advice_dedupe (session_id, dedupe_key, create_time)
);

CREATE TABLE agent_execution_flow_receipt (
  project_id VARCHAR(64) NOT NULL,
  actor_id VARCHAR(64) NOT NULL,
  operation VARCHAR(64) NOT NULL,
  request_id VARCHAR(128) NOT NULL,
  request_hash VARCHAR(64) NOT NULL,
  result_json LONGTEXT NOT NULL,
  create_time BIGINT NOT NULL,
  PRIMARY KEY (project_id, actor_id, operation, request_id)
);

CREATE TABLE agent_execution_flow_policy (
  project_id VARCHAR(64) NOT NULL,
  revision INT NOT NULL DEFAULT 1,
  mode VARCHAR(16) NOT NULL DEFAULT 'OBSERVE',
  policy_json LONGTEXT NOT NULL,
  actor_id VARCHAR(64) NOT NULL,
  update_time BIGINT NOT NULL,
  PRIMARY KEY (project_id)
);
```

关系校验沿用项目service层模式：先验证真实session与project一致，再读plan；activity/advice不得通过只传sessionId绕过来源授权。plan和advice的历史变化以receipt和现有安全事件保留；advice响应payload中存独立 `response:{outcome,reasonCategory,reason,actorId,at}`，后续状态变为RESOLVED仍保留原APPLIED/DEFERRED/DISMISSED，不丢失采纳统计依据。

策略表无记录时使用编译内置OBSERVE v1，不在GET隐式写库。PUT先检查既有配置管理权限再锁定项目，expectedRevision=0首次建行；之后CAS更新。OFF只关闭自动观察与建议，不停用原运行和收尾事实核对。若需整体回退新完整性协议，停止给新运行声明flowProtocol；已声明的运行按其固定协议完成或用户取消，不中途静默降级。

## 附录 B：请求与响应实例

下面是接口结构示例，ID均为说明占位符，不是有效执行事实，不能直接提交测试结果。

### B.1 首次登记并封存范围

工具：`metersphere.execution_flow.plan_save`。实际请求必须使用真实已登记run.scope及真实用例hash。

```json
{
  "projectId": "<projectId>",
  "sessionId": "<sessionId>",
  "requestId": "flow-plan-part-1",
  "expectedRevision": 0,
  "seal": true,
  "capabilities": {
    "protocol": "execution-flow.v1",
    "activityCoverage": "BOUNDARY_ONLY",
    "boundaryAdvice": true,
    "durableResume": true,
    "packageComposition": false
  },
  "items": [{
    "itemKey": "<existingScopeKey>",
    "caseId": "<caseId>",
    "caseHash": "<64-char-content-hash>",
    "state": "PENDING",
    "dependencies": [],
    "steps": [{
      "stepKey": "<original-step-identity>",
      "required": true,
      "expectedHash": "<64-char-expected-hash>",
      "state": "PENDING"
    }]
  }]
}
```

响应：`{planId,revision:1,scopeHash,sealed:true}`。sealed后若首次登记capabilities不含ACTION_SUMMARY，不能由一次活动上报自动扩大观察覆盖；修改能力用审计的plan metadata revision，执行范围仍不可缩减。

所有写入先验证JSON字段及授权，再在事务内按顺序锁定、查receipt、检查CAS、写状态和receipt。不能先产生建议再发现状态未保存。

### B.2 局部暂挂

工具：`metersphere.execution_flow.transition`，`from/to`必须与当前条目状态匹配。

```json
{
  "projectId": "<projectId>",
  "sessionId": "<sessionId>",
  "requestId": "flow-suspend-item-a-attempt-1",
  "expectedRevision": 3,
  "itemKey": "<existingScopeKey>",
  "from": "RUNNING",
  "to": "SUSPENDED",
  "suspension": {
    "category": "EXTERNAL_CONDITION",
    "missingCondition": "缺少可操作的多版本待审记录",
    "evidenceRefs": ["<ownedEvidenceId>"],
    "completedStepKeys": ["<finishedStepKey>"],
    "remainingStepKeys": ["<remainingStepKey>"],
    "requiredSupport": "提供满足前置条件且允许本轮操作的记录引用",
    "recoverySteps": "核对环境和记录当前状态后，从剩余步骤继续",
    "conditionRefs": ["audit-record-ready"],
    "unknownOperationRefs": []
  }
}
```

缺evidenceRefs时可使用有来源的观察事件引用，但必须至少有一种真实依据；不能填虚构ID。暂挂理由枚举 `EXTERNAL_CONDITION|PERMISSION|DEVICE|DATE|EXTERNAL_RECEIPT|ENVIRONMENT`，不设“难/耗时”类别。恢复transition附 `resumeObservationRef`，服务核对归属；观察声明不等于平台独立证明条件满足，保留验证级别。

### B.3 自然边界消费建议

工具：`metersphere.execution_flow.boundary`；同boundaryId幂等只投递原结果，刷新不生成新提醒。

```json
{
  "projectId": "<projectId>",
  "sessionId": "<sessionId>",
  "requestId": "flow-boundary-case-a-1",
  "boundaryId": "case-a-attempt-1-ended",
  "kind": "CASE_END",
  "itemKey": "<existingScopeKey>",
  "progressRevision": 8
}
```

kind允许 `CASE_END|BLOCKED|BEFORE_RESUME|BEFORE_FINISH`。建议返回结构：

```json
{
  "mode": "ADVISE",
  "advice": [{
    "id": "<adviceId>",
    "revision": 1,
    "ruleId": "LOCAL_STALL_WITH_READY_WORK",
    "reason": "当前项已有外部条件阻塞，另有独立可执行项",
    "nextAction": "保存恢复位置，继续已就绪项；相关阶段结束后检查回补",
    "allowedResponses": ["APPLIED", "DEFERRED", "DISMISSED"],
    "expireTime": 0
  }],
  "telemetryCoverage": "BOUNDARY_ONLY"
}
```

expireTime实际填服务器未来毫秒；示例0仅表示字段位置。建议不能包含业务写操作参数，不能自动产生EXCLUDED迁移。

### B.4 有必要重复时拒绝建议

工具：`metersphere.execution_flow.advice_respond`，由宿主自然边界处理，不要求用户额外确认。

```json
{
  "projectId": "<projectId>",
  "sessionId": "<sessionId>",
  "adviceId": "<adviceId>",
  "requestId": "flow-advice-response-a",
  "expectedRevision": 1,
  "outcome": "DISMISSED",
  "reasonCategory": "NECESSARY_WORK",
  "reason": "正在用资产中心原单号独立核对金额和发放时间，页面切换具有明确验证目的"
}
```

服务返回revision/status/suppressedUntil；不得因DISMISSED将run标FAIL、减少预算或立即升级再次提醒。重复问题被理由解释后，只在抑制到期且仍有新的连续无进展证据时重新评估。

### B.5 服务层事务伪代码

```java
@Transactional(rollbackFor = Exception.class)
public FlowReceipt transition(TransitionRequest request) {
    external.requireSession(request.projectId(), request.sessionId(), true);
    repository.lockSession(request.projectId(), request.sessionId());
    var replay = repository.findReceipt(currentActor(), "TRANSITION", request.requestId());
    if (replay.isPresent()) return requireSameRequestHash(replay.get(), request);
    var plan = repository.lockPlan(request.projectId(), request.sessionId());
    requireNonTerminalSessionAndExpectedRevision(plan, request.expectedRevision());
    var item = repository.loadItem(plan.id(), request.itemKey());
    stateMachine.validate(item, request, plan); // 不请求浏览器、不生成业务数据
    repository.updateItemAndPlanRevision(item, request);
    advice.expireResolvedAdvice(request.sessionId(), deltaOf(item, request));
    return repository.saveReceiptAndReturn(request, plan.revision() + 1);
}
```

伪代码中的repository、stateMachine方法必须在T1实现并有真实事务测试；签名可按项目DTO细化，权限、锁序、幂等先于业务更新的顺序不可省略。服务端始终验证提交结果引用属于本会话与用例；仅有客户端传入PASS字符串不能提升为独立验证级别。
