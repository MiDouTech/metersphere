# MSP 智能质量平台重构研发追踪 · 草稿

工作树基线 d5e4e58c2d5abc9d12ad0300d44f359e1f7e320b，用户 2026-12-15 授权独立分支并行重构。需求映射沿用[方案 v0.1 第 8 节](../product_md/MSP-智能质量工程平台重构方案-v0.1-20261215.md)。不替代原工作台、运行入口或既有个人配置。开发测试与线上验收分开。

| 需求 | 入口 | 前端 | 后端 | 持久化 | 测试目标 |
| --- | --- | --- | --- | --- | --- |
| Q01 | /quality/handoff | Handoff.vue | 本人引用交接与核销 | 短期交接记录 | 过期、重放、身份隔离 |
| Q02 | 终端 msp | 复用 MCP 客户端 | project.permissions.get 与任务领取 | 复用令牌 | 身份来自认证上下文、异常脱敏 |
| Q09 | /quality/whitebox | Whitebox.vue | 变更与覆盖率核对 | 报告快照 | 版本错配、零分母、拒绝无权限写入 |
| Q11 | /quality/overview | 质量工作台 | GET /execution-runs | 复用已有来源 | 跨项目响应隔离、空态、混合来源不得推算业务通过率 |

Q03～Q08、Q10 与 Q11 的多引擎、版本交付范围按产品映射逐项跟踪。迁移只针对隔离验证环境。系统不得将演示数据、标签或工具可用性作为真实业务验收证据。

| 增量需求 | 入口 | 前端 | 后端 | 数据 | 验收 |
| --- | --- | --- | --- | --- | --- |
| Q06、Q08 证据分析 | /quality/evidence | 双文件比对或 JTL 稳态样本分析 | POST /ai/quality/evidence | 仅内存，拒绝超大文件、重复表头、非法采样 | 前导零、集合差异、分位数、错误率、采样不足、不把分析当正式执行 |

按项目读取和执行权校验。用户需提供脱敏且来自相同筛选快照的文件。证据分析不启动外部引擎，不修改原结果。

| 需求 | 入口 | 前端 | 后端 | 数据 | 验收 |
| --- | --- | --- | --- | --- | --- |
| Q11 计划统计 | 工作台 | 选计划看三组独立统计 | GET /ai/quality/plans 及 /summary | 复用三个有效关联查询 | 未执行、失败、跳过、受阻、零分母、跨项目拒绝 |

| 需求 | 入口 | 前端 | 后端 | 数据 | 验收 |
| --- | --- | --- | --- | --- | --- |
| Q03 | MCP 用例库 | 复用项目成员、评审和计划页 | 精确检索成员、校验关联和回读 | 复用成员和关联 | 同名、项目白名单、失效身份 |
| Q04 | 功能用例导入 | 数据需求预检、逐行确认 | case-imports 任务及 requirements | 192，按成功行和用例版本绑定 | 旧三表、错行、跨项目、重复请求 |
| Q05 | /quality/reservations | 实例占用与核对 | ReservationController | 191，占用及事件 | 争抢、过期隔离、恢复 |
| Q07 | 本机 CLI | 复用终端 | Apifox 本机适配 | 本机执行记录 | 断言、节点错误、重放 |
| Q08 | 本机 CLI | 脚本静态检查 | JMX 解析 | 不上传脚本 | 固定目标、依赖和脚本风险 |
| Q10 | /quality/mini | 工程和设备协助记录 | MiniProgramController | 190，证据分类 | 模拟器、真机分开 |
| Q11 | 工作台计划质量 | 保存、回读、判定缺口 | plans/snapshots | 193，项目计划快照 | 只读不可保存，重复请求不覆盖原统计，空分母不判通过 |


Q07 回读路径为 /quality/evidence → Evidence.vue → POST /ai/quality/evidence 的 APIFOX 类型。仅接收 CLI 脱敏摘要，限定同项目，按 HTTP、业务码、引擎、断言四种维度核对，不落库。测试跨项目、空断言、失败及未知状态。


## 开发验证记录 · 2026-12-15

本地分支 `codex/msp-quality-rebuild-20261215` 起点为 `metersphere/main` 的 `d5e4e58c2d5abc9d12ad0300d44f359e1f7e320b`。原工作区保留 `codex/security-scan-remediation-20261207`，开始和复核时均有 144 条状态记录。未拷贝原工作区的业务改动，没有切换原分支、推送、部署或修改业务库。原项目运行健康仍需独立确认。

### 功能边界

- Q01、Q02　网页从 `/ai/execution/handoff` 生成本人排队任务的短期引用，十分钟过期，支持撤销和替换。MCP 领取再次校验用户、项目、渠道、任务状态及能力。CLI 使用有效 MSP Token 和本机 Codex 登录态，终端必须能从已授权环境获得令牌。MCP 私有子进程的变量不会自动传给其他终端。未验证真实桌面唤起后用户发送、领取、续期及回写。
- Q03　MCP 有精确成员检索及计划、评审关联预览、分项提交、原始和当前回执。每批 1 至 50 条。H2 测试替代了下游写服务，真实计划和评审写入、完整版本审批仍需联调。工具参数见 [CLI 说明](../../metersphere-mcp/README.md)。
- Q04、Q05　旧三表兼容。可选“测试数据需求”表按用例序号、数据集ID、数据版本ID、数量读取，最多 500 行。仅成功导入、明确勾选且服务端复核通过的行可绑定。/ai/reservations 按系统、环境、商户、对象类型及来源编号互斥。过期、结果未知须先核实。删除会拒绝活动占用、未决占用及当前用例修订的引用。未自动接管原有执行器的取数、恢复和消费，尚无完整跨资产影响图和自动选测。
- Q06、Q07　证据分析核对 CSV 编号、JTL 样本及 Apifox CLI 脱敏摘要，内存处理，不回写正式结论。无自动下载、业务数据回放或可信签名。项目 9143491 可见自动化测试入口，两次点击超时，页面仍处于接口管理，无法核实场景和断言。Apifox CLI 2.2.12 已用本机回环 GET 样例验证，拒绝对外部地址执行。
- Q08　对提供的 6 个 JMX 仅做静态检查，7 个线程组、26 个 HTTP 采样器、29 段非空内嵌脚本。5 个文件有固定目标，7 组无显式持续时间，两项依赖未核实。未运行用户脚本。JMeter 5.6.3 实跑自建无网络 SleepTest，单线程 10 个样本，校验主动停止、超时、互斥、结果篡改和重放拒绝。仅适用于本机验证，不支持真实业务负载调度。早期手工试验循环未如期退出，已终止并更正。全包并发测试曾遇停止回执未返回，已加入文件替换重试和最长十秒的确认等待，超时仍报未核实。
- Q09　/ai/whitebox 接收单 Java 模块变更清单和 JaCoCo XML，保存报告。未在真实 CI 验证，也未接入多语言构建节点或变异测试。清单工具要求已提交且干净的源码和 POM，不在待审分支伪造基线。
- Q10　/ai/mini-program 记录协助与证据。CLI 支持本机工程检查，已开启自动化端口时可只读核对当前页面。使用本地协议测试服务，缺少真实工程、开发者工具连接及设备，无法验证相机、扫码、定位、支付等路径。
- Q11　/quality/overview 读取最近 50 条可见执行，按计划分开统计有效关联的功能用例、接口用例、接口场景。/ai/quality/plans/snapshots 回读最近 30 个快照。保存要求报告读取及计划执行权。未覆盖跨引擎依赖编排、统一结果追踪、故障恢复、证据签名或自动发布决策。无新增外部告警。示例 43 项仅验证计算口径，无真实提效基线。

### 实际命令

在独立工作树根目录使用 PowerShell。后端为定向测试，未运行整个仓库全部套件。应用打包跳过前端文件复制，前端构建单独验证。日志在本机忽略目录 `.build`，不上传测试材料。

```powershell
$env:MAVEN_OPTS='-Xmx900m'; .\mvnw.cmd -o -pl backend/services/agent-integration -am test "-Dmaven.compiler.useIncrementalCompilation=false" "-Dmaven.antrun.skip=true" "-Dtest=AgentExecutionCheckpointServiceTests,AgentCheckpointResumeTests,AgentHumanRequestConcurrencyTests,AgentCaseAssociationTests,DataAssetServiceTests,DataAssetBatchServiceTests,DataAssetRecordServiceTests,QualityPlanTests,AgentOrganizationMemberTests,FunctionalCaseWorkbookSheetsTests,CaseImportRequirementPreviewTest,AgentCaseImportStageTests,AgentCaseImportActionValidationTests,AgentCaseImportDiagnosticsTests,MiniProgramTests,ReservationServiceTest,QualityIdentityTests,QualityEvidenceTests,WhiteboxServiceTest,PersonalHandoffTests,AgentInspectionTests,AgentTaskClaimServiceTests,AgentMcpStreamableServiceTests,AgentRuntimeRoleAccessTests" "-Dsurefire.failIfNoSpecifiedTests=false"
python scripts/test-quality-migrations.py --integration
.\mvnw.cmd -o -pl backend/app -am package "-Dmaven.compiler.useIncrementalCompilation=false" "-DskipTests" "-DskipAntRunForJenkins=true" "-Dmaven.antrun.skip=true"
Push-Location frontend
npm.cmd run build
npm.cmd run type:check
node scripts/verify-api-contracts.mjs
node scripts/verify-route-tabs.mjs
node scripts/verify-permission-resource-coverage.mjs
node --test scripts/test-quality-workspace.mjs
node_modules/.bin/eslint.cmd src/views/quality src/router/routes/modules/quality.ts src/views/case-management/caseManagementFeature/components/import/importJob.vue src/views/case-management/caseManagementFeature/components/import/index.vue --ext .vue,.ts
node_modules/.bin/stylelint.cmd --fix "src/views/quality/*.vue"
node_modules/.bin/playwright.cmd test e2e/quality-workspace.spec.ts --list --reporter=list
Pop-Location
Push-Location metersphere-mcp
$env:MS_JMETER_HOME='C:\SoftWare\apache-jmeter-5.6.3'
$env:MS_APIFOX_CLI_ENTRY=(Resolve-Path node_modules/.apifox-check/package/bin/cli.js).Path
npm.cmd test
Pop-Location
git diff --check
```

| 检查 | 结果 | 证据 |
| --- | --- | --- |
| 后端定向 | 用例管理 7，Agent 113，失败、错误、跳过均 0 | alljava.log |
| MySQL 8 | 临时回环实例执行迁移 188 至 193 和唯一性验证。4 项导入集成测试通过，另重跑 1 项 H2 计划测试，不重复计数 | mysql-it.log |
| 后端 package | 通过，生成 backend/app/target/app-3.x.jar | package.log |
| 前端 | Vue 类型检查、生产构建、路由、权限、契约、改动页面 lint 通过。4 项组件脚本测试通过。Vite 存量 eval 和分块警告仍在 | type-latest.log、build-new.log、routes.log、res.log、contracts.log、lint-last.log、vue-unit.log |
| MCP | 编译及 145 项测试通过，无跳过。含本机 Apifox 和离线 JMeter | mcp-final.log |
| Playwright | 仅列出 1 项，未执行浏览器用例 | 需要隔离运行环境及登录态 |

### 外部验证条件

按用户要求不执行 Docker 镜像构建。本机未找到 docker、podman 或常规 Docker Desktop 可执行文件。仅在有本次代码对应的预置隔离镜像、独立的数据库和存储测试密码环境变量时使用以下命令。未启动或更改 CDS。前端需指向同一独立后端，PW_BASE_URL 限回环，PW_STORAGE_STATE 指向独立测试账号登录态文件，MS_QUALITY_ORG 和 MS_QUALITY_PROJECT 来自隔离项目。账号需有智能执行读取、运行及测试计划读取权限。不要提交登录态。

```powershell
docker compose -p msp-quality-verify -f deploy/quality-verify.compose.yml up -d --no-build --wait
Invoke-RestMethod http://127.0.0.1:17071/actuator/health/readiness
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-quality-environment.ps1
Push-Location frontend
node_modules/.bin/playwright.cmd test e2e/quality-workspace.spec.ts --reporter=list
Pop-Location
```

尚无完整应用启动、真实前后端会话、正式部署、独立审查或线上验收结论。需要独立测试环境、可脱敏复现的 Apifox 场景、具有明确目标及预算和依赖的隔离性能场景、实际 CI 构建和微信工程与设备。正式验收等待用户部署通知。当前改动不应作为已达到上线条件的版本。
