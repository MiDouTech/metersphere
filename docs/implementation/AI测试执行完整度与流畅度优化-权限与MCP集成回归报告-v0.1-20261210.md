# AI测试执行完整度与流畅度优化：权限与MCP集成回归报告 v0.1

日期：2026-12-10。实现分支：`codex/execution-flow-20261210`。基线：`7813f3f93503552f0dd2a334163154eb70fe2f93`。
本次对应用户要求重新回归权限、MCP配套、功能、衔接及集成，不包含数据准备建设。原实现和历史验证见[实施与验证记录](AI测试执行完整度与流畅度优化-实施与验证记录-v0.1-20261210.md)。

本地相关回归通过：后端299次、Node116项、浏览器组件6项、技能同步2项，相关编译和构建通过。扩大路由回归保留基线失败；当前不是部署后验收结论。

## 权限回归

| 检查点 | 实际路径与证据 |
|---|---|
| 当前角色、无新增Scope | 使用数据库中scopes=[]的有效Token，经真实MCP gateway、RuntimeRoleAccess、BusinessAccess和9个原生handler进入真实事务服务；完整场景成功，不需要追加Scope |
| READ与RUN隔离 | 只有READ时4个读工具允许、5个写工具拒绝；撤销READ后4个读工具均拒绝；拒绝发生在业务写入前 |
| 管理策略权限 | 执行RUN权限不能代替ADMIN，策略写入拒绝后数据库无策略记录；原OBSERVE策略可读 |
| 当前身份和撤权 | 同一旧请求撤权后不能重放成功；数据库白名单变更、Token过期/撤销/停用/绑定用户改变、账号停用及无身份均被拒绝 |
| 会话与项目归属 | 同用户其他Token不能接管会话；项目不符或会话actor不符不能读取结果；外部会话原Token/actor边界保留 |
| Web角色路径 | 静态Web会话身份适配器加真实数据库权限查询，验证读取、ADMIN撤权、READ撤权；未宣称完成真实登录/SSO验收 |

新增 `ExecutionFlowAuthorizationIntegrationTests` 使用生产RBAC、业务资产/会话归属服务、事务代理、MCP分发及H2数据库。项目别名解析、限流以及Web身份适配器使用隔离测试替身；实际权限判断没有Mock。既有执行器会话继续沿用组织业务资产权限与项目执行权限，不引入新的Token Scope或放宽既有权限。

## MCP接口配套回归

- 原生MCP与Node各9个工具名称一致，均具备对应真实服务。`execution-flow-requests.json`由Java schema validator和Node Zod共同读取；9份schema合法样例和5份schema非法样例校验一致，Node逐项原样转发工具名及参数。
- MCP JSON-RPC入口实际串联计划保存/读取、状态迁移、活动保存、边界建议、建议分页/响应、收尾核对及指标读取，泛型响应缓存故意不注入，以验证新协议确实使用来源归属和自身回执。
- 原请求重放仍重新授权。限流保留AGENT_RATE_LIMITED及retryable/RETRY_ORIGINAL_REQUEST，幂等冲突保留IDEMPOTENCY_CONFLICT及QUERY_OPERATION，工具不存在保留MCP_TOOL_NOT_FOUND；不会被脱敏修正统一误吞为internal。
- REST复用已有Web入口和双路径Controller，Node通过原生MCP接入；本次不是在远端测试环境调用尚未部署的新接口。

## 功能、衔接与集成回归

| 要求 | 覆盖证据 |
|---|---|
| R1 原始范围、步骤冻结 | 真实计划/用例contract、CAS、依赖、原始步骤hash及不可覆盖结果；缺步骤不能完整收尾 |
| R2/R3 低干扰纠偏 | 黄金30轨迹、新信息/合理等待保持安静、自然边界投递、默认OBSERVE、冷却/限流/必要工作抑制 |
| R4 暂挂与独立推进 | 保存真实阻塞证据；独立条目可继续，依赖不盲目越过；恢复证据、轮次及权限校验 |
| R5 收尾一致性 | Plan→Progress持久化UNKNOWN→CompletionReview→真实Lifecycle.finish，含真实MySQL RR快照竞态/当前读验证 |
| R6 阶段知识复用 | 固定版本/hash/读取目的/当前授权账本；缓存不替代权限，缺正文按需补读 |
| R7 执行包集成 | 两个实际本地下载ZIP入口、DAG输入输出绑定、输出引用恢复、同源多槽位、原生步骤核对；未知写入不重放；身份/租约失效停止全局调度 |
| R8 监控和策略 | 浏览器真实生产组件6项隔离测试；只读权限、分页、失效上下文、保存时刷新、无焦点抢占；网络为测试传输，非已部署E2E |
| R9 错误与诊断 | 权限/SQL/未知分类区分、SQLState/错误码保留、未知大写异常文本不作错误码；HTTP filter/header/body/日志使用同一安全trace，包含合法NONE边界 |

## 本次发现及修复

1. `ExecutionFlowDiagnostics`原先把除业务异常外的错误统一标为FLOW_STORAGE_UNAVAILABLE；权限拒绝接口仍正确拒绝，但日志误导排查。现按已登记分类、真实错误枚举、SQL异常区分，未知固定internal，不记录任意异常原文。
2. REST异常handler对权限及未知异常另造trace，导致请求头、执行流日志与响应编号分裂。现复用安全的异常/请求/MDC追踪编号，缺少合法值才生成；保留原HTTP状态、提示及已登记错误码。
3. 新执行流MCP对未知普通MSException不把任意大写消息作对外错误码或日志分类；网关正式限流/幂等冲突等恢复协议保留。其他工具的既有协议不调整。登记分类复用AgentSafeErrorMapper原有安全消息表，不通过格式正则放行任意大写消息；项目标识缺失/歧义等既有分类和专用提示保持。

所有上述反例均先失败复现，再修复并回归；没有修改执行器建议阈值、自动跳过、业务中止或权限规则。

## 验证命令与结果

本次实际日志在忽略目录 `.superpowers/regression-permissions-*`。后端测试次数包含继承执行的计划测试，不等同于同数量独立业务场景。

| 命令 | 本轮结果 |
|---|---|
| `npm test --prefix metersphere-mcp` | 116通过，0失败/跳过；包含原Node全部回归和新增跨语言工具合同 |
| `cd frontend; pnpm exec playwright test --config e2e/execution-flow.config.ts` | 6通过；组件隔离验收 |
| `cd frontend; pnpm exec eslint src/api/modules/execution-flow.ts src/views/execution/components/ExecutionFlowSummary.vue src/views/execution/components/ExecutionAdviceList.vue src/views/execution/external-executors.vue src/views/execution/runs.vue src/views/execution/reuse-packages.vue` | exit0 |
| `cd frontend; pnpm run build` | exit0，含vue-tsc及Vite生产构建；既有eval/大包警告保留 |
| `python -m unittest discover -s scripts -p test_sync_execution_flow_skills.py` | 2通过 |
| `python scripts/sync-execution-flow-skills.py` | 本机9文件0待同步，未覆盖无关技能内容 |
| `git diff --check` | 通过；仅保留工具生成文件的换行提示，无内容差异 |
| 下列后端package命令 | exit0，29个测试类共299次执行，0失败/错误/跳过，含31次真实MySQL |
| `./mvnw.cmd -q -pl backend/services/agent-integration test '-Dtest=AgentMcpWriteRoutingTests'` | 当前分支及未修改基线各重跑，均1项失败：既有bug.batch_update路由检查。与新execution_flow路由无关；未弱化测试，不声称全仓回归通过 |

后端最终命令（原生MySQL监听127.0.0.1:13336，使用任务独立数据目录，测试随机库自动清理）：

```powershell
./mvnw.cmd -q -pl backend/services/agent-integration package '-DskipAntRunForJenkins=true' '-Dtest=Execution*Tests,AgentRunLifecycleTests,AgentExecutionPackageServiceTests,AgentExecutionProgressServiceTests,AgentMcpBundleServiceTests,AgentRuntimeRoleAccessTests,AgentTokenFilterTests,AgentTokenServiceTests,AgentTokenProjectAccessTests,AgentTokenScopeParserTests,AgentScopeAssertTests,AgentTokenRateLimiterTests,AgentMcpStreamableControllerTests,AgentMcpStreamableServiceTests,ExternalExecutor*Tests,BusinessGovernanceExceptionHandlerTests,AgentSafeErrorMapperTests' '-Drun.mysql=true'
```

修复前还执行了同范围的 `-am package` 和相关模块回归，后续生产改动后重新执行上述模块完整package；没有以先前通过替代修改后的验证。MySQL为8.0.46隔离本地实例，不连接线上数据库。

## 修改文件

本次新增/修改（此前实现的其余文件未在本轮修改）：

- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/AgentSafeErrorMapper.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/ExecutionFlowDiagnostics.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/AgentMcpStreamableService.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/controller/BusinessGovernanceExceptionHandler.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/AgentSafeErrorMapperTests.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/ExecutionFlowAuthorizationIntegrationTests.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/ExecutionFlowDiagnosticsTests.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/ExecutionFlowHttpTests.java`
- `metersphere-mcp/test/executionFlowTools.test.mjs`
- `metersphere-mcp/test/fixtures/execution-flow-requests.json`
- 本报告及实施记录中的回归索引。

## 未执行验证、已知风险及交付边界

- Docker镜像构建按用户要求不执行；Docker/podman不可用，未启动完整MSP应用容器、未完成其健康检查。已启动隔离MySQL并实际完成数据库回归；这不等于全应用健康验收。
- 本分支未部署，不能用旧部署通知替代新版本发布。真实远端MCP、Web登录、部署后业务主链路和真实执行效率/准确率对照尚未验收；本地集成不能证明远端已可用。
- 部署后需先确认版本/工具发现，再用真实授权账号检验READ/RUN/ADMIN、白名单和会话归属，执行完整主链路。健康检查沿用实际部署入口：`Invoke-WebRequest "$env:MSP_TEST_BASE_URL/actuator/health"`，401不是健康通过；不得猜测或修改环境基础设施。
- 独立技术复审不代替指定左殇批准。指定审查聊天当前不可读，仍未提交、合并、推送或自行部署；新的差异须复审，不沿用上轮哈希批准。
- 已知扩大路由回归失败必须保留；不能据本次相关回归宣称整个仓库全部通过。

## 提交前原仓库钩子补充

原pre-commit的type:check通过后，完整lint-staged发现测试目录4条lint规则错误；修复嵌套三元、Promise回调返回值、权限替身默认导出与location全局引用，未关闭规则。仅调整测试/测试配置及其格式，生产代码不变；权限替身继续保留原named导出，默认导出复用同一函数。

修复后重新执行完整原pre-commit（`npm run type:check`及`npm run lint-staged`）exit0，原commit-msg检查exit0，6项Playwright组件回归再次通过。此前后端299次和Node116项对应的生产代码、Node工具及断言未变。此次新增差异重新独立复审，不沿用第六版哈希批准。

涉及测试文件：`frontend/e2e/execution-flow.config.ts`、`frontend/e2e/execution-flow.spec.ts`、`frontend/e2e/fixtures/execution-flow/error.ts`、`main.ts`、`permission.ts`、`transport.ts`和`vite.config.ts`（后五项位于同一fixtures目录）。
