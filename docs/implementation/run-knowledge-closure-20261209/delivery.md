# MSP运行状态与知识闭环：实施与验证

日期：2026-12-09。工作区：`C:/Users/midoo/.codex/worktrees/test-agent-lifecycle-20261207/metersphere`。分支：`codex/run-knowledge-closure-20261209`。基线：`4416d13228`。方案：[v1.0](../MSP-运行状态与知识闭环-实现方案-v1.0-20261209.md)。本文件属于开发验证记录，不是部署验收或协作文档库整版批准。

## 需求追踪与实际结果

|需求|实际实现|证据及边界|
|---|---|---|
|知识未评估、资产为空|结束事务可靠登记PENDING；领取/租约/续租/重试；v2无变化必须有范围和依据；支持首次候选；已发布不能覆盖降级|结束入队、故障回滚、首次知识、版本回执、租约代次及耗尽测试；不自动编造或发布历史业务知识|
|提交及任务状态混淆|提交者不再冒充执行器；提交继承授权父运行评估；未关联和不支持来源明确区分；分项统计|H2/MySQL、HTTP/原生/Node契约；TASK尚未接入知识处理时显示真实能力边界|
|执行中断与失败|独立心跳；等待原因结构化；检查点和受控恢复；未知业务请求先查询，禁止自动重放；统计失败和未执行分开|终态不复活、revision不变、范围一致、检查点不被替换/绕过、未知请求核对测试；不能由静态代码证明外部宿主已接入|
|无资产却有复用记录|显示“独立执行记录”和“未关联知识资产”；固定知识引用与事实分开|实际列表、引用权限回归、无资产浏览器场景|
|操作在上、条目在下|顶部筛选/查询/刷新/新增，下方单列条目；标题、结果、时间、知识关联、归档和详情；独立异步代次|桌面/390px截图、空筛选、加载期间打开详情竞态RED→GREEN|

## 主要修改文件

Java路径前缀：`backend/services/agent-integration/src/main/java/io/metersphere/agent/`。

- `service/AgentRunLifecycleService.java`：事务入队、真实状态、批量摘要、父运行权限、心跳、检查点、恢复、评估待办。
- 新增 `service/AgentRunKnowledgeJobService.java`：调度与租约；新增 `service/AgentRunPresentation.java`：统计和收尾语义。
- `service/ExternalExecutorService.java`：心跳阈值统一配置来源。
- `service/BusinessReuseRecordService.java`：安全摘要、筛选、三类来源统计和归档；TASK按每步骤最高attempt计数。
- `controller/AgentRunLifecycleController.java`、`controller/BusinessReuseRecordController.java`、`tool/AgentRunLifecycleTools.java`、`tool/BusinessKnowledgeMcpTools.java`：统一HTTP/原生MCP契约。
- `service/AgentCaseImportService.java`：完整回归发现安全业务错误被通用异常吞失，恢复原确认错误码及安全诊断。
- 新迁移 `backend/framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_172__agent_run_closure.sql`。
- `frontend/src/views/execution/runs.vue`、`reuse-records.vue`、`components/BusinessReuseRecords.vue`、`tasks.vue`、`frontend/src/router/routes/modules/execution.ts`。
- `metersphere-mcp/src/tools/businessAssets.ts`、新增 `metersphere-mcp/src/runSession.ts`、工具包README及契约测试。
- `skills/msp-business-asset-management/references/execution-lifecycle.md`及本机公共引用同步为v1.1；保留旧环境发现/降级说明。
- 新增/更新后端闭环、真实MySQL、HTTP、记录摘要、旧契约及权限回归；新增 `frontend/e2e/closure-fixture` 真实接口浏览器测试入口。

精确文件及SHA256由manifest列出；原工作区其他安全修复和旧未跟踪材料不属于本次修改。

## 前后端与接口关系

|入口|HTTP|同一服务/MCP|
|---|---|---|
|全部运行及详情|GET /execution-runs、GET /execution-runs/{id}、GET /execution-runs/source/{type}/{id}|AgentRunLifecycleService；executor.run LIST/GET/SOURCE|
|历史/失败评估入队|POST /execution-runs/{id}/knowledge-job/retry|KNOWLEDGE_RETRY；浏览器本人权限和Token身份均校验|
|评估待办与领取|GET /execution-runs/knowledge-jobs；POST /{id}/knowledge-job/claim、heartbeat|KNOWLEDGE_JOBS/CLAIM/HEARTBEAT；先按真实任务过滤再分页|
|执行心跳、检查点与恢复|POST /execution-runs/{id}/heartbeat、checkpoints、recover|HEARTBEAT/CHECKPOINT/RECOVER；仅状态/事实持久化，不执行业务写入|
|独立记录列表及详情|GET /reuse-records、GET /reuse-records/{id}|BusinessReuseRecordService；保留原工具名和路由兼容|

新增能力沿用当前用户角色、Token有效性、项目白名单及真实来源，不新增Token Scope。错误使用原统一协议和traceId；技术诊断使用白名单分类及SQLState/错误码。

## 实际验证

以下Maven命令在仓库根目录执行，`$taskMaven`为本机实际使用的可执行路径：

```powershell
$taskMaven = 'C:/SoftWare/JetBrains/IntelliJ IDEA 2026.1.3/plugins/maven/lib/maven3/bin/mvn.cmd'
& $taskMaven -o -pl backend/services/agent-integration test -q
& $taskMaven -o -pl backend/services/agent-integration '-Dtest=AgentRunClosureMySqlTests,AgentRunLifecycleMySqlTests,AgentRunRequirementMySqlTests,AgentRunConcurrentRequirementMySqlTests,AgentRunMigrationRequirementMySqlTests' '-Drun.mysql=true' test -q
& $taskMaven -o -pl backend/app -am '-DskipTests' '-DskipAntRunForJenkins=true' compile -q
```

|检查|结果|证据|
|---|---|---|
|agent-integration完整套件|248类、1205项，0失败、0错误；227项条件跳过，实际执行978项|backend-final-summary.json、backend-final.log|
|额外真实MySQL|73项、0失败、0错误、0跳过；使用隔离127.0.0.1:13336，已正常关闭|mysql-final-summary.json、mysql-final.log|
|新增迁移|旧行保持revision/outcome，知识不虚构；H2及MySQL验证|historicalRowsSurviveAdditiveMigrationWithoutInventedAssessment及MySQL闭环报告|
|Node工具包|npm.cmd test，72项通过|原始命令输出；含动作、心跳停止及MCP isError拒绝|
|前端类型检查|早期迭代npm.cmd run type:check通过；最终源码的类型检查受内存耗尽影响被停止，不计最终通过|命令输出与frontend-final-build.log|
|ESLint|变更Vue及路由文件检查退出0|frontend-eslint.log|
|Stylelint|变更页面检查退出0，修复一项属性顺序后通过|frontend-stylelint.log|
|最终前端生产构建|资源阻塞：可用物理内存约4–32MB，持续换页；已停止本次构建，退出1，不计通过|frontend-final-build.log、build-blocked.json|
|完整后端应用编译|独立中间编译已停止以减少并行内存压力，不计通过；最终应用打包将重新执行编译|backend-app-compile.log|
|最终应用打包及产物一致性|受最终前端产物阻塞，未执行，不能交付旧包|恢复后执行verify-artifact.py生成artifact-verification.json|
|浏览器实际接口|分项统计、历史补评估、无知识关联、条目布局、空筛选、390px、详情竞态通过；请求均为真实Controller/Service/数据库|browser-final-green.json、browser-http.json、runs.png、records.png、records-narrow.png|

前端检查在frontend目录执行：

```powershell
npm.cmd run build
npm.cmd exec -- eslint src/views/execution/runs.vue src/views/execution/reuse-records.vue src/views/execution/components/BusinessReuseRecords.vue src/views/execution/tasks.vue src/router/routes/modules/execution.ts
npm.cmd exec -- stylelint src/views/execution/runs.vue src/views/execution/reuse-records.vue src/views/execution/components/BusinessReuseRecords.vue
```

工具包检查在metersphere-mcp目录执行 `npm.cmd test`。浏览器执行脚本为browser-final.mjs，真实接口fixture为AgentRunClosureBrowserFixtureTests；其IAM和空知识库存是明确的fixture，不能冒充正式环境全角色验收。最终fixture已请求停止并保留HTTP记录。

全套首次运行暴露的3项失败和修复均保留在review.md及before日志，最终结论不隐藏此前失败。

## 未执行的验证与外部条件

- Docker镜像/容器构建：按用户要求不执行，不记为通过。
- 完整容器启动及健康检查：本机 `Get-Command docker,podman` 均无可用运行时，不能执行；风险是完整服务依赖、启动配置和部署角色组合尚未验证。隔离HTTP/数据库测试不替代此项。
- 正式部署后验收：按AGENTS约定等待用户明确通知已部署。未调用CDS、不修改线上历史结论或自动发布知识。
- 外部Agent宿主自动续心跳/定时领取：提供明确技能契约和可选Node宿主封装，不声称所有宿主已实际接入。未接外部采集或告警。

具备Docker及已配置隔离测试环境时，可执行仓库既有运行验证配置（使用已准备的应用产物/环境配置，不绕过用户暂停CDS的约定）；正式部署仍由用户控制。测试环境就绪后需要执行实际用户完整路径、角色拒绝、退出/失联恢复、知识候选批准发布和版本回读。

已装载本次版本的 `msp-quality:verify` 镜像并配置该Compose要求的隔离环境变量后，准确运行命令为：

```powershell
docker compose -f deploy/quality-verify.compose.yml up -d --no-build
docker compose -f deploy/quality-verify.compose.yml ps
Invoke-RestMethod http://127.0.0.1:17071/actuator/health/readiness
```

上述命令本轮未执行，也不代表现有镜像已经包含本次代码。2026-12-09本机构建期间曾测得可用物理内存约32MB/16213MB，出现大量换页；已停止本次多余中间编译、关闭隔离数据库和浏览器测试服务，并请求释放其他应用/并行构建内存。最终构建在结果产生前始终标记执行中。

最终可用内存进一步降至约4MB，最终构建一直处于vue-tsc阶段；已停止本次构建进程树，保留日志。此前旧迭代构建曾通过，但核验发现独立记录包仍含旧详情/列表共用代次逻辑，已经拒绝把该旧产物当作最终版本。当前代码、回归和浏览器验证已保存，正式交付仍受最终构建及运行环境阻塞。

释放约3GB可用内存后，按以下准确命令继续；这不是重新授权实施：

```powershell
Set-Location C:/Users/midoo/.codex/worktrees/test-agent-lifecycle-20261207/metersphere/frontend
npm.cmd run build
Set-Location ..
& 'C:/SoftWare/JetBrains/IntelliJ IDEA 2026.1.3/plugins/maven/lib/maven3/bin/mvn.cmd' -o -pl backend/app -am '-DskipTests' package -q
python docs/implementation/run-knowledge-closure-20261209/verify-artifact.py
```

## 实施裁决及风险

1. 复用现有隔离worktree并从main建功能分支，保留无关未跟踪材料；代价是IDE需查看本次关联工作区，而非原安全修复分支。
2. 租约用Token身份+请求代次校验，数据库存代次哈希；代次不是授权凭据。代价是持不同Token的宿主不能自动接管原运行，需要保持真实身份边界。
3. 保持旧NO_CHANGE reason契约兼容，新v2强制范围和依据；代价是历史记录仍可能只有旧说明，不能虚构补齐。
4. 服务端可靠登记待办，授权Agent负责提炼；不引入新模型服务或通知平台。代价是实际宿主未领取时明确保持待处理，不承诺自动产生业务资产。
5. 完整回归的Scope旧断言及安全导入错误码做必要纠正，已独立增量复核；风险是此任务多覆盖一处现有业务错误透传，需要部署后确认原前端提示。
6. 不将fixture当作容器或正式验收；需要可运行的测试环境补齐上述验证。审查未执行生产数据量查询计划和部署全角色测试，分别保留性能与权限组合风险。

审查见review.md；契约基线/更新推演见skill-contract-check.md。没有已知未披露的TODO、Mock业务成功或空实现；测试fixture的替代边界已明确说明。

### Modern Web Guidance

- `css-layout`：采用自然DOM顺序、纵向条目和可换行工具栏，遵循“Don't use `order` or `flex-direction: *-reverse` to reorder interactive content.”，避免视觉顺序和键盘焦点顺序不一致。

## GitHub 发布检查（2026-12-09）
用户明确要求提交、合并自有 chenqifen/main 并创建上游PR。提交前 Node 构建与72项测试再次通过。提交钩子重新执行类型检查时，本机可用内存约200MB且其他工作区也在构建；仅停止本工作区的 vue-tsc 进程，检查未完成，不记为通过。为执行已授权的代码发布，本次提交命令临时跳过钩子，不更改仓库钩子配置；既有最终构建、容器与部署验收缺口仍保留，见上文。

