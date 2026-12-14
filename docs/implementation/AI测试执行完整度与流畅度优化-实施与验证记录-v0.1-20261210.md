# AI测试执行完整度与流畅度优化：实施与验证记录 v0.1

日期：2026-12-10。需求依据：[详细实现方案v0.1](AI测试执行完整度与流畅度优化-详细实现方案-v0.1-20261210.md)。

## 范围和状态

实现位于独立分支 `codex/execution-flow-20261210`，基线 `7813f3f93503552f0dd2a334163154eb70fe2f93`。不覆盖主工作区的无关安全改造。测试数据准备独立方案不在本次实现中。

本文件区分本地实现证据、独立审查和部署验收。默认OBSERVE；普通建议没有abort、自动排除或修改业务结果的执行权。Node模块需要真实宿主显式接入，工具包存在不等于通用Agent已自动接入。

## 需求追踪和前后端对应

| 要求 | 已实现位置 | 核心验证 |
|---|---|---|
| R1 原始范围/必要步骤冻结 | ExecutionPlanService、迁移175、Node executionPlanner | scope一致、步骤hash、真实case定义、CAS、结果不能覆盖required/expected |
| R2 识别无价值重复 | ExecutionActivityService、ExecutionAdvicePolicy、宿主recordActivity | 黄金30轨迹；新信息/目的/方法/合理等待保持安静；不同用例不串建议 |
| R3 独立低频建议 | ExecutionAdviceService、ExecutionFlowTools、executionFlowHost | 每边界最多1；10分钟间隔、每小时3条、20分钟冷却、NECESSARY_WORK抑制；不使用人工commands |
| R4 暂挂/独立推进/回补 | plan transition、executionPlanner | 暂挂必须有真实证据/恢复支持；依赖未就绪不执行；不自动EXCLUDED |
| R5 收尾不遗漏 | completion_review、AgentRunLifecycleService FINISH | 必需步骤缺失/剩余可执行项/持久化UNKNOWN拒绝正常收尾；旧协议兼容、CANCELED保留 |
| R6 知识阶段复用 | knowledgeReadLedger、协议guide及本机技能引用 | 固定版本/hash/目的/授权上下文；正文缺失补读；缓存不代替授权 |
| R7 包组合和恢复 | ExecutionPackageCompositionContract、packageComposition、fixedPackageDownload | 旧包兼容；受限schema、DAG/断言覆盖、固定hash；两ZIP入口真实本地执行；UNKNOWN写入不重放 |
| R8 低干扰/回退 | 项目policy、监控抽屉和运行详情ExecutionFlowSummary | OBSERVE零投递；OFF停观察/建议；无弹窗/跳页/抢焦点；权限和断网状态 |
| R9 可诊断/准确报告 | MetricsService、Diagnostics、统一错误映射 | 原始总数和分母/用户排除分列；准确率及因果效果UNKNOWN；SQLState/错误码与traceId故障注入 |

前端入口为现有执行器监控抽屉、外部运行详情和执行包列表；复用原有路由与权限。API模块 `frontend/src/api/modules/execution-flow.ts` 对应真实 `ExecutionFlowController`，没有产品Mock。`frontend/e2e/fixtures`仅用于组件隔离测试。

后端前缀 `/ai/execution-flow`（兼容 `/api/ai/execution-flow`）：

| 方法/路径 | 服务/权限 |
|---|---|
| POST /plans、GET /{session}/plan | savePlan/get；RUN/READ及当前会话归属 |
| POST /{session}/transitions | transition；RUN，冻结定义、依赖、CAS及回执校验 |
| POST /{session}/activity | append；RUN，有界摘要和乱序标记 |
| POST /{session}/boundaries | boundary；RUN，仅此处评估投递，读取历史不生成建议 |
| GET /{session}/advice、POST /{session}/advice/{id}/response | list/respond；READ/RUN，响应CAS/过期/同键重放 |
| POST /{session}/completion-review、GET /{session}/metrics | review/get；READ及归属 |
| GET /policy、PUT /policy | READ/ADMIN，项目锁及配置CAS |

原生MCP/Node暴露九个 `metersphere.execution_flow.*` 工具；Web策略写入不作为额外MCP工具。所有新能力沿用当前身份RBAC、项目白名单和来源校验，不新增Token Scope。

## 数据、配置、兼容和使用

新增迁移 `V3.7.2_175__execution_flow_guidance.sql`，只增加计划、条目、活动、建议、回执、项目策略六张表。默认策略OBSERVE，无额外基础设施/外部告警平台。旧运行无新协议计划时保持旧FINISH行为。

接入操作及字段见 [执行流协议](../agent-guides/execution-flow-v1.md) 和 [Node README](../../metersphere-mcp/README.md)。FINISH传 `data.flowPlanRevision`、`data.completionReviewHash`；UNKNOWN未核实不能正常收尾，用户取消仍可CANCELED并保留事实。

本机五个技能目标文件及四份协议副本已同步，版本哈希见 [本机同步清单](../agent-guides/execution-flow-skills-manifest.json)。只覆盖当前用户本机，不代表远端/其他Agent实例已更新。同步脚本默认dry-run，`--apply`才写入；坏标记预检失败不写任何目标。

## 本地验证命令和边界

工作目录为本实现工作区；完整日志保存在忽略目录 `.superpowers`。

| 命令 | 实际结果/边界 |
|---|---|
| `npm test --prefix metersphere-mcp` | 115通过；包含宿主建议/持久化超时降级、两节点实际ZIP入口与UNKNOWN零重放；测试数据和传输为隔离fixture |
| `cd frontend; pnpm exec playwright test --config e2e/execution-flow.config.ts` | 6通过；真实生产组件+测试专用传输替身，不是部署后端到端验收 |
| `cd frontend; pnpm exec eslint src/api/modules/execution-flow.ts src/views/execution/components/ExecutionFlowSummary.vue src/views/execution/components/ExecutionAdviceList.vue src/views/execution/external-executors.vue src/views/execution/runs.vue src/views/execution/reuse-packages.vue` | 通过；仅改动范围检查 |
| `cd frontend; pnpm run build` | exit0，含vue-tsc无输出类型检查及Vite生产构建；旧依赖eval/大包警告保留 |
| `python -m unittest discover -s scripts -p test_sync_execution_flow_skills.py` | 2通过；预检原子性、坏标记、dry-run、幂等及保留无关文字 |
| `python scripts/sync-execution-flow-skills.py` | 本机9文件与源协议一致，无待同步差异 |
| `./mvnw.cmd -q -pl backend/services/agent-integration -am package '-DskipAntRunForJenkins=true' '-Dtest=Execution*Tests,AgentRunLifecycleTests,AgentExecutionPackageServiceTests,AgentExecutionProgressServiceTests,AgentMcpBundleServiceTests,AgentRuntimeRoleAccessTests' '-Dsurefire.failIfNoSpecifiedTests=false' '-Drun.mysql=true'` | 最终reactor打包exit0；选定200项全部通过、0跳过，其中原生MySQL 8.0.46实际执行31项（包含继承执行的计划测试，不等同于200个独立场景）。真实Spring MVC/事务代理+H2迁移和故障回滚测试已执行，身份适配器为隔离测试替身 |
| `./mvnw.cmd -q -pl backend/services/agent-integration test '-Dtest=AgentRunLifecycleTests,AgentExecution*Tests,AgentMcp*Tests,Execution*Tests'` | 扩大回归179项：1失败、12跳过；失败为既有bug.batch_update路由。未修改基线在独立工作区仅运行AgentMcpWriteRoutingTests，复现相同失败，不能宣称扩大回归全部通过 |

MySQL环境验证命令：本机隔离实例监听13336，设置 `MSP_FLOW_TEST_MYSQL_USER` / `MSP_FLOW_TEST_MYSQL_PASSWORD` 后运行 `./mvnw.cmd -pl backend/services/agent-integration test '-Dtest=ExecutionFlowMySqlTests' '-Drun.mysql=true'`。测试建立随机前缀隔离库并清理，不连接线上。本次补查找到原生MySQL 8.0.46，使用全新任务数据目录、仅127.0.0.1:13336和隐藏进程完成31项真实数据库测试；数据不来自线上。实际FINISH与progress.save的RR快照竞态先复现错误放行ALLOWED，修复后返回FLOW_REMAINING_WORK。容器及部署后验收仍分开处理。

## 审查、未执行验证与真实风险

- 指定左殇聊天 `0538c5c8-3cb8-4047-a0c6-73d2b1d63eb0` 经应用read_thread返回无可读匹配，当前工具无法定位该指定审查入口，已在当前窗进行精确差异交接；独立技术审查另行进行，不能冒称指定人已批准。
- 当前差异未提交、未合并、未推送、未自行部署。须指定审查通过；改动后重新审查具体差异。旧部署通知不能视作本分支已部署。
- Docker镜像构建按用户要求不执行。Docker命令不存在，未执行容器启动/健康检查；也未启动依赖完整基础设施配置的MSP全应用。原生MySQL隔离实例的启动/ping/真实数据库测试已经实际执行。MVC上下文启动不等于全应用启动。
- 新版本正式测试环境完整主链路、OFF/OBSERVE/ADVISE同条件真实对照、独立准确率/效率样本，均须本分支经审查、发布后验证；本地隔离测试不能替代。不存在可据此承诺的提速百分比。
- 必须保留扩大回归既有失败，不弱化断言或将失败写成通过。当前可验证的是本次功能的本地行为，尚不是上线或部署验收结论。

## 回退

项目策略切回OBSERVE/OFF，停止自动建议投递，保留原始计划/结果/人工纠正。旧客户端忽略可选组合契约仍按单包执行；回退应用保留新增表和真实记录，不回滚任何业务操作。


## 独立审查修订及实际边界

第一轮独立技术审查结论为不适合合并；针对其Critical/Important已增加失败复现并修复：

| 问题 | 修复和回归 |
|---|---|
| 手写FINISH覆盖已记录FAIL/暂挂/排除；空范围绕过 | 校验冻结范围、checkpointResults和实际步骤判定；全不适用不称PASS；对应ExecutionPlanServiceTests先失败后通过 |
| 暂挂覆盖/恢复消除UNKNOWN | 顶层不可丢失集合；逐operation、条目、用途绑定的核对观察；反复暂挂和后续状态不复活已核对项 |
| 草稿不能单独封存、TEXT缺id | 非空草稿允许空批次seal；TEXT按固定版本position身份；至少一个required；权威case键强绑定，自由场景HOST_DECLARED |
| 同会话任意事件充步骤证据/排除 | 精确STEP_RESULT/RECOVERY/RECONCILE requestKey及事件类型；不接受跨条目引用和伪resultRef；EXCLUDE引用对应条目的用户指令 |
| 组合重用旧输入/断言；UNKNOWN换节点被遗漏 | 来源及完整组合hash冻结；确认输出hash/不可变引用；checkpoint所有未核对动作保留，新组合不得擦除 |
| operationKey未传入口、发出前失败误记未知 | run(context,input,signal)；发出前FAILED/无副作用；发出后不确定UNKNOWN；明确失败断言complete但passed=false |
| 输出全文进检查点，包状态收尾不可见 | 白名单引用及hash；完整nodes+actions envelope；真实进度服务H2数据库保存/读取并参与completion_review |
| 旧边界/回执再投递、过期误称恢复 | planRevision/current policy/status/expiry过滤；历史读取派生过期；窗口消失不能称恢复进展 |
| 主动作等待活动发送、边界越过在途摘要 | 有界后台串行队列；自然边界有界确认，未确认即放弃本次建议；不停止业务 |
| 大计划被逐活动全量读取 | 一批一次索引读取item_key集合 |
| MySQL授权查询后的快照和并发重放 | READ_COMMITTED与当前读回执/计划/条目；增加真实授权查询快照、同键双写、收尾与恢复互斥测试，实际MySQL已执行并通过，部署后仍需验收 |
| 保存时刷新导致永久saving | 保存与读取/上下文代次分离，迟到策略读取不得覆盖写入意图；UI回归由失败转6项通过 |
| 只有完成数、策略文字硬编码 | 补真实失败/步骤判定、就绪分母、最近进展/待确认步骤；策略版本/限流读取服务端；拒绝状态文案如实显示 |

这些修复没有赋予建议服务自动跳过、自动重试业务写入或取消业务的能力。第二版差异需按确切哈希复审；不能沿用第一轮否决前的差异结论。

自由检查点缺少权威原始用例映射时，仅能保证已冻结宿主声明不丢失，不能独立证明一份未结构化文档中的全部原始步骤已录入。MSP用例应使用case绑定和真实contract，不能以HOST_DECLARED冒称独立用例覆盖。

本地只同步当前用户的技能。没有实际远端宿主接入或新版本部署证据，不能宣称所有Agent已自动纠偏，也不承诺速度和准确率提升比例。



## 第二轮复审修复和最终送审范围

- 合法反拓扑DAG恢复使用本轮verified集合，父节点输出/hash验证前子节点不允许写入；不信任宿主残留outputs。MANUAL/READ_ONLY RECONCILE_REQUIRED遵守恢复契约。持久化及回读能力在业务调用前校验。
- 组合writer以executionComposition命名空间保存，保留知识账本、阶段资料和非本组合动作。标准progress.save在同一CAS内合并并保护新协议UNKNOWN，不能换客户端或只存阶段资料将其擦除；按原操作身份及服务器pendingEpoch/pendingSince核对后解除。旧非新协议客户端保持原合同。
- FINISH读取进度使用当前读，真实RR并发测试覆盖授权先建立旧快照、等待progress.save提交UNKNOWN，再进入真实finish入口的时序。修复前明确复现错误放行，修复后拒绝并保留EXECUTING。
- 恢复证据绑定当前suspensionRevision及观察时间，步骤确定FAILED/PASSED不可反向上报。初始定义不能伪造执行时间和已有结论；计划读取维持原scope顺序。
- 活动确认跟踪有限未确认批次，重送同请求并核对完整原生回执后可以恢复当前运行建议；覆盖缺口亦可在新的完整窗口后退出。不同动作类别不混算重复读取。

本地验证均为真实执行命令与回执，包含H2事务/MVC、原生MySQL及独立SDK/组件测试；不是现网Agent接入或部署后业务主链路验收。修复后第五版精确差异另送独立技术复审，指定审查仍待可访问入口，当前不视为合并批准。

## 第三轮复审修复

- 重复operationKey一律拒绝；nodes、namespace actions与顶层动作从同一规范集合产生，避免检验与落库不一致。缺少合法状态返回安全业务错误，不泄露异常。新增ExecutionCompositionIdentityTests覆盖首次与更新写入。
- 组合按真实compositionKey隔离保存，TASK业务节点通过operationKeys绑定原生步骤。UNKNOWN核对证据须同时匹配任务、步骤、可用状态及本轮时间；同任务无关图片不能充当核对依据。
- writer保留其他组合UNKNOWN但不阻挡独立条目，所有未知操作仍参与FINISH核对。已确认输出本轮不可读时保存验证问题、暂停依赖项并继续独立节点，既不抹掉历史也不重放写入。
- 组合hash使用稳定二进制键排序，跨宿主locale一致；新增本地回读失败、独立槽位、原生步骤映射和诊断脱敏回归。Node 115项通过。
- 实测心跳可冒充暂挂观察的反例后，事件依据限定OBSERVATION/DEVIATION/FAILED及合法证据；不额外增加按用例重复采集共享前置条件的要求。

## 第四轮复审修复

- 全局身份/租约失效在包加载、入口执行、输出保存、已确认输出回读各阶段统一判定。按原权限尝试保存发出前FAILED或发出后UNKNOWN后停止整个组合，禁止继续调度独立业务写。保存检查点失败同样直接退出。普通单节点输出引用故障仍允许独立工作继续，不扩大普通建议的打断权。
- 新增Node回归循环三个阶段和五种稳定错误码，共15种组合，原代码复现不拒绝/继续调度，修复后全部通过。Node总计115项通过。
- 首次保存时含服务端管理字段executionCompositions的请求，在旧协议early return前拒绝，防止只存槽位不存收尾动作。新增真实progress.save/get/completion_review测试，先复现错误接受，修复后拒绝且数据库无伪记录；随后合法envelope保存、读回及收尾unknownOperations一致。
- 最终相关reactor package exit0，200次测试执行0失败0错误0跳过，含31次真实MySQL。第四轮直接反例已修复；第五版确切快照交只读复审，指定审查批准仍单独保留。

## 修改文件清单

以下为相对仓库根目录路径，共77个文件；不含忽略的构建产物、依赖目录及日志。

- `backend/framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_175__execution_flow_guidance.sql`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/controller/BusinessGovernanceExceptionHandler.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/controller/ExecutionFlowController.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/dto/ExecutionFlowRequest.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/AgentExecutionProgressService.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/AgentExecutionReuseContract.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/AgentMcpBundleService.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/AgentMcpStreamableService.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/AgentRunLifecycleService.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/AgentRuntimeRoleAccess.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/AgentSafeErrorMapper.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/BusinessGovernanceException.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/ExecutionActivityService.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/ExecutionAdvicePolicy.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/ExecutionAdviceService.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/ExecutionCompositionProgressGuard.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/ExecutionFlowDiagnostics.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/ExecutionFlowMetricsService.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/ExecutionFlowRepository.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/ExecutionFlowSupport.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/ExecutionPackageCompositionContract.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/ExecutionPlanService.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/tool/AgentMcpArgumentValidation.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/tool/functional/AgentExecutionPackageTools.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/tool/functional/ExecutionFlowTools.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/AgentRuntimeRoleAccessTests.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/ExecutionAdvicePolicyTests.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/ExecutionAdviceServiceTests.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/ExecutionCaseCoverageTests.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/ExecutionCompositionIdentityTests.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/ExecutionCompositionProgressTests.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/ExecutionFlowDiagnosticsTests.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/ExecutionFlowFinishMySqlTests.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/ExecutionFlowHttpTests.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/ExecutionFlowMySqlTests.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/ExecutionPackageCompositionTests.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/ExecutionPlanServiceTests.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/tool/ExecutionFlowToolContractTests.java`
- `backend/services/agent-integration/src/test/resources/execution-flow/golden-traces.json`
- `docs/agent-guides/execution-flow-skills-manifest.json`
- `docs/agent-guides/execution-flow-v1.md`
- `docs/implementation/AI测试执行完整度与流畅度优化-实施与验证记录-v0.1-20261210.md`
- `docs/implementation/AI测试执行完整度与流畅度优化-详细实现方案-v0.1-20261210.md`
- `frontend/e2e/execution-flow.config.ts`
- `frontend/e2e/execution-flow.spec.ts`
- `frontend/e2e/fixtures/execution-flow/error.ts`
- `frontend/e2e/fixtures/execution-flow/index.html`
- `frontend/e2e/fixtures/execution-flow/main.ts`
- `frontend/e2e/fixtures/execution-flow/permission.ts`
- `frontend/e2e/fixtures/execution-flow/transport.ts`
- `frontend/e2e/fixtures/execution-flow/vite.config.ts`
- `frontend/src/api/modules/execution-flow.ts`
- `frontend/src/views/execution/components/ExecutionAdviceList.vue`
- `frontend/src/views/execution/components/ExecutionFlowSummary.vue`
- `frontend/src/views/execution/external-executors.vue`
- `frontend/src/views/execution/reuse-packages.vue`
- `frontend/src/views/execution/runs.vue`
- `metersphere-mcp/README.md`
- `metersphere-mcp/src/executionFlowHost.ts`
- `metersphere-mcp/src/executionFlowTypes.ts`
- `metersphere-mcp/src/executionPlanner.ts`
- `metersphere-mcp/src/fixedPackageDownload.ts`
- `metersphere-mcp/src/index.ts`
- `metersphere-mcp/src/knowledgeReadLedger.ts`
- `metersphere-mcp/src/packageComposition.ts`
- `metersphere-mcp/src/tools/executionFlow.ts`
- `metersphere-mcp/src/tools/executionPackages.ts`
- `metersphere-mcp/test/executionFlowHost.test.mjs`
- `metersphere-mcp/test/executionFlowTools.test.mjs`
- `metersphere-mcp/test/executionPlanner.test.mjs`
- `metersphere-mcp/test/fixedPackageDownload.test.mjs`
- `metersphere-mcp/test/fixtures/composition-progress.json`
- `metersphere-mcp/test/knowledgeReadLedger.test.mjs`
- `metersphere-mcp/test/packageComposition.integration.test.mjs`
- `metersphere-mcp/test/packageComposition.test.mjs`
- `scripts/sync-execution-flow-skills.py`
- `scripts/test_sync_execution_flow_skills.py`

## 后续权限与MCP集成专项回归

用户要求重新回归后，补充真实权限数据库、MCP入口、Web权限路径及共享Node/Java合同，并修复日志分类与HTTP/MCP追踪和脱敏衔接。此前77文件清单和计数属于第五版历史送审快照；本轮新增文件、最终命令及结果以[专项回归报告](AI测试执行完整度与流畅度优化-权限与MCP集成回归报告-v0.1-20261210.md)为准，新的差异单独复审。
