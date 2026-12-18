# 质量工程夜间开发记录 · 2026-12-15

独立工作树 msp-quality/metersphere，分支 codex/msp-quality-rebuild-20261215。以原方案 Q01–Q11 及本机验证记录为起点。应用体验库仅限本机，原系统、CDS、Kafka 和真实业务环境不变。按北京时间 12 月 16 日 08:00 收尾。夜间续跑时先看此文、Git 状态和 .build/live，确认没有重复的构建或实例。

| 需求 | 入口 | 实现 | 接口 | 数据 | 验证目标 |
| --- | --- | --- | --- | --- | --- |
| Q06、Q11 导出核对回写 | 质量工程 → 执行证据分析 | Evidence.vue、EvidenceRegistration.vue | /ai/quality/plans，/ai/quality/evidence 下的 cases、commit、receipt | 194，仅保存摘要和回执，不保存 CSV | 只分析不改状态、确认再执行、项目隔离、修订过期拒绝、超时回读、相同请求不重复执行、原计划统计同步 |
| Q04、Q05 计划选数 | 质量工程 → 业务实例占用 | 按计划定位当前用例修订的数据集及用量 | 计划列表及需求查询 | 复用 192 与数据资产 | 过期版本、权限、跨项目和占用确认 |
| Q01、Q02 个人任务 | 终端 msp task | status、watch | 复用原生 MCP 查询 | 不新增凭据或权限 | 撤权、断开、超时和终态，不重复发起任务 |

CSV 文件仅在本次页面操作的内存中使用。服务端按规则重新计算，用户必须确认授权操作。预期一致与预期存在差异分别判定，后者只能验证差异存在，不能证明特定编号或数量正确。接口错误只展示安全分类和追踪号。实时计划统计与历史快照分开，禁止将预执行计入正式结果。

## 18:43 现场

主会话正在执行。变更已写入工作树，前端 type:check、8 项组件脚本、改动 Vue 的 ESLint 与 Stylelint、后端 Maven 7+126 定向测试通过。CLI 11 项查询定向测试。真实体验环境依然为原本机版 15176/18182，勿重复启动。新版生产构建正在生成 .build/night-dist，状态见 .build/night-status.log。后续核实主会话是否仍在进行集成，切勿并发操作这套环境。当前改动尚未以真实 MySQL、浏览器验证。计划采用单独目录打包新版，隔离库升级前确认当前 .build/live/db.py 校验，使用 .build/live 下现有本机进程和独立库，禁止读取用户其他配置或复制凭据。正式登记新用例只用当前体验项目的专用隔离测试用例。

## 18:54 隔离集成与下一轮需求追踪

前端生产构建、类型检查、ESLint、路由、权限资源、接口契约均通过。后端 7+128 项定向用例，MCP 151 项含本地引擎，应用离线打包通过。已备份沙箱，重启本工作树体验应用。Flyway 217 → 218 条迁移记录，目标版本 3.7.2.194，readiness UP。浏览器四项通过，真实断开成功回包后通过查询找回失败结果，再次独立执行通过并刷新回读。数据库核实失败与通过各 1，执行历史 2 → 4。计划核对需求没有触发预约。旧记录中“未启动”由本轮现场记录更新。不是外部验收。

| 需求 | 入口和实现 | 服务端 | 数据及异常 | 验证 |
| --- | --- | --- | --- | --- |
| Q06 回包中断且遗失请求号 | EvidenceRegistration、我的登记记录 | GET /ai/quality/evidence/receipts | 复用194，本人、当前项目、20条分页，仅摘要，拒绝越权 | 项目切换丢弃迟到响应，翻页，查询失败，浏览器回读 |
| Q11 核实正式结果 | 登记成功 → PlanSummary | 复用 plans、summary、snapshots | 携带计划与页码，按当前组织项目验明计划，失效提示重新选择 | 对照用例两次真实执行的 1/2 与 2/2，通过率变化不改快照 |


## 19:04 效率测量

| 需求 | 入口 | 实现与边界 | 接口和数据 | 验证 |
| --- | --- | --- | --- | --- |
| 产品 §1.2 配对回放 | 本机 msp benchmark compare <file> | CLI 按新接入、成熟回归、真机分组。纳入维护与接管工时，差异范围及质量倒退阻止收益认定 | 纯本机读取脱敏 JSON，复用 msp，不请求网络、不写平台、不提取 Token。输出样本数、人工/墙钟中位数与 P95、成本等 | 错配、跳过、质量下降、受阻、零耗时、重复样本、异常脱敏及整组计算；模拟数据不证明实际提效 |


## 19:11 验证白盒入口

| 需求 | 入口及实现 | API | 测试数据和校验 |
| --- | --- | --- | --- |
| Q09 | Whitebox.vue、原 WhiteboxManifest.py | /ai/whitebox 和请求号详情 | 临时 Git 样例库，真实 JUnit + JaCoCo 离线采集，单分支漏测。浏览器向独立沙箱导入并回读。错配的目标提交须拒绝且不生成新记录。 |

第二轮 7+131 项后端定向测试、17 项前端脚本、第二次生产构建和类型检查、四项浏览器测试、MySQL 全新库 188–194 通过。新版入口 http://127.0.0.1:15176，历史记录与失效链接另已实测。累计两轮各一条失败和一条通过，历史 6 条，原快照仍 2 条。执行测试时显式指定 2 条有效用例的专用计划，不可套用其他项目。新 CLI 测量连同旧测试 155 项通过。


## 19:14 数据需求与实例预约关联

白盒补测已通过。真实临时 Git 仓库与 JUnit、JaCoCo 离线生成首轮样例，核对变更行 1/1、分支 1/2、错配拒绝、刷新回读。MySQL 按构建查询只有 1 条报告。生成器 9 项测试通过。未验证实际业务 CI 的身份与采集目录。

| 需求 | 入口 | 实现 | 接口和迁移 | 验证 |
| --- | --- | --- | --- | --- |
| Q04–05 从计划选数后保留使用目的 | 业务实例占用、PlanRequirements、Reservation | 明确展示计划、用例、修订、需求量，预约仍须选记录并确认；普通手工预约兼容 | 原 reservations 命令，新增可选 planId、caseId、caseRevision，迁移195。校验项目、权限、最新修订、有效关联、绑定版本、用量，保留过期隔离 | 身份、跨计划、旧修订、并发超量、重放、普通预约、前端取消/切换、占用历史与真实数据库 |


## 19:27 真实预约检查和可复验证据

独立库备份后升级到 3.7.2.195（219 条记录），健康检查 UP。定向 Java 7+137 通过。三份前端组件脚本 25 项通过。空库迁移 188–195 通过，包括旧预约字段全空兼容及半套关联信息拒绝。使用隔离项目唯一合成数据集 quality-night-orders、版本 quality-night-v1，绑定 case2 当前修订，需求量 1，3 个不同编号，均 RETAINED，local-qa 仅本机，禁生产。数据通过专用隔离库夹具插入，不能作为导入功能验收。

真实 HTTP 并发的独立脚本验证通过。旧修订 409，两个不同实例并发争最后一个名额分别为 200 和 409，同请求号重复查询返回原 ID，数据库只有一条 HELD。转入 UNKNOWN 后再占返回 409，VERIFY_UNUSED 后可再次占用，最后释放。两笔测试占用均为 RELEASED，未触发外部业务。

以下命令在独立工作树运行，.build 下是本机临时验证环境与受限日志，不提交，不复制登录态。真实脚本只对已经核对的隔离项目有效。

```powershell
python scripts/test-quality-migrations.py
python -B scripts/test_quality_whitebox_manifest.py -v
$env:MS_QUALITY_CI_FIXTURE = python scripts/quality-whitebox-fixture.py
$env:MS_QUALITY_PROJECT = Get-Content .build/live/project
$env:MS_QUALITY_ORG = '100001'
$env:MS_QUALITY_READ_PLAN = Get-Content .build/live/plan
$env:MS_QUALITY_WRITE_PLAN = $env:MS_QUALITY_READ_PLAN
$env:MS_QUALITY_WRITE_CASE = Get-Content .build/live/case2
$env:MS_QUALITY_RESERVATION_FIXTURE = 'quality-night-orders'
$env:PW_STORAGE_STATE = (Resolve-Path .build/live/state.json).Path
$env:PW_BASE_URL = 'http://127.0.0.1:15176'
node .build/live/demand-race.cjs
Push-Location frontend
node --test scripts/test-quality-workspace.mjs scripts/test-quality-plan-link.mjs scripts/test-quality-reservation-source.mjs
node scripts/verify-api-contracts.mjs
node scripts/verify-route-tabs.mjs
node scripts/verify-permission-resource-coverage.mjs
npm.cmd run type:check
node_modules/.bin/vite.cmd build --config ./config/vite.config.prod.ts --outDir ../.build/night-dist3
node_modules/.bin/playwright.cmd test e2e/quality-workspace.spec.ts e2e/quality-whitebox.spec.ts e2e/quality-reservation.spec.ts --reporter=list --output=../.build/live/test-results
Pop-Location
$env:MAVEN_OPTS='-Xmx900m'; .\mvnw.cmd -o -pl backend/services/agent-integration -am test "-Dmaven.compiler.useIncrementalCompilation=false" "-Dmaven.antrun.skip=true" "-Dtest=AgentExecutionCheckpointServiceTests,AgentCheckpointResumeTests,AgentHumanRequestConcurrencyTests,AgentCaseAssociationTests,DataAssetServiceTests,DataAssetBatchServiceTests,DataAssetRecordServiceTests,QualityPlanTests,QualityEvidenceWritebackTests,PlanRequirementServiceTest,AgentOrganizationMemberTests,FunctionalCaseWorkbookSheetsTests,CaseImportRequirementPreviewTest,AgentCaseImportStageTests,AgentCaseImportActionValidationTests,AgentCaseImportDiagnosticsTests,MiniProgramTests,ReservationServiceTest,QualityIdentityTests,QualityEvidenceTests,WhiteboxServiceTest,PersonalHandoffTests,AgentInspectionTests,AgentTaskClaimServiceTests,AgentMcpStreamableServiceTests,AgentRuntimeRoleAccessTests" "-Dsurefire.failIfNoSpecifiedTests=false"
$env:MAVEN_OPTS='-Xmx900m'; .\mvnw.cmd -o -pl backend/app -am package "-Dmaven.compiler.useIncrementalCompilation=false" "-DskipTests" "-DskipAntRunForJenkins=true" "-Dmaven.antrun.skip=true"
Push-Location metersphere-mcp
$env:MS_JMETER_HOME='C:\SoftWare\apache-jmeter-5.6.3'
$env:MS_APIFOX_CLI_ENTRY=(Resolve-Path node_modules/.apifox-check/package/bin/cli.js).Path
npm.cmd test
Pop-Location
```

只在本机受控样例验证，未访问用户业务服务。按用户要求不执行 Docker 镜像构建，本机没有 Docker，容器启动和探针未执行。未启动 CDS、Kafka。应用就绪仅指原生本机 Java。未做上游提交、正式发布验收、外部 CI 身份验证、业务真机、用户脚本真实负载和 43 条真实对照回放。CLI 示例 120 / 70 来自说明文档的构造样本，不计作实测。

## 19:37 轮次记录与续跑入口

当前本机体验版为 msp-quality-local-20261215-demand，后端 Flyway 195，应用已启动，入口 http://127.0.0.1:15176/#/quality/overview 。不需要再启动一套。详情以 .build/live 下服务进程和健康探针为准。前端 Vite 生产构建、vue-tsc、质量工程及 E2E 文件 ESLint、页面 Stylelint、权限、路由、接口检查通过。后端离线打包通过。CSV、白盒、预约三个 spec 合跑 6/6 通过，见 .build/live/night-full.log。预约初次定位旧按钮超时，另一次两个过渡中的弹窗导致测试失败。改为命名按钮、根据确认文案匹配弹窗，使用正常接口释放测试预约，再单测和整组回归通过。数据库最终 5 条 RELEASED，0 条占用，CSV 失败/通过各 3 条，计划执行历史 8 条，快照 2 条，样例白盒构建 2 份。截图 .build/live/history.png 与 live-summary.png 为第二轮实际浏览器记录。git diff --check 通过，原系统工作区仍 144 项，未做提交或推送。

下一轮优先按产品第 6、7 节推进 Q11。先复查平台已有 execution-runs、任务详情、断点和报告模型，在质量工作台提供失败原因和证据跳转，核实重试保留首次结果、缺证据不计通过，避免增加平行调度系统。Q07/08 检查本机引擎的运行结果能否受控归档、核查和回读。每批先记录需求追踪再动代码，按实际改动增量验证，避免反复启动大型构建。工作树内 .build/live 的 db.py 已校验本机专用目录，密码和登录态只留原处。勿读出凭据、勿重置沙箱、勿向业务环境发送请求。正式部署、完整 43 条对照、实际 Apifox、性能与小程序真机仍未验收。

## 19:45 Q11 工作台运行核查

| 需求 | 入口 | 实现 | 接口与配置 | 验证 |
| --- | --- | --- | --- | --- |
| 由异常定位原始尝试和证据 | 质量工作台 → 执行中心 | Overview.vue 分类提示，runs.vue 复用详情抽屉、步骤失败原因、前次运行、归档回执 | GET /execution-runs 追加可选 sourceId，要求指定 sourceType，复用授权过滤后按来源与编号查询。详情仍按服务端返回的行读取，不引入表、Scope 或自动重跑 | 同编号跨类型/跨项目、缺记录、断开、空证据、撤权、旧响应和重试，链接仅触发读取 |


19:58 浏览器发现首次联调异常。运行详情按尝试 ID 读取成功，恢复进度接口需要任务 ID，原页面误传尝试 ID 得到 403，导致整个页面跳权限错误。修正入口 runs.vue 中 TASK 的进度关联为 rootId，外部执行器仍传会话 ID。MsExecutionProgress 局部处理进度不可读，保留已授权详情，不扩大任何权限。验收浏览器请求和刷新前后的失败原因。

20:01 在同一服务上增加运行来源错误隔离。即便任务尝试和会话具有完全相同的 ID，外部上报异常也只属于会话。脚本 test-quality-run-link.mjs 新增 5 项，含错项目、错类型、异步过期、原始失败步骤和空明细。现有 4 组前端脚本合跑 30/30，后端 4 组 83/83，应用已重新打包并启动，健康 UP。隔离库使用合成已结束任务 quality-local-history（首次失败 local-first 和缺明细成功 local-retry），无真实调度或外部动作。首次浏览器脚本未过的原因与已实施修正见 19:58，第二次构建正在进行，等 .build/night-status.log 中 vite5、run-e2e 和 type 状态，不要重复启动。

```powershell
$env:MAVEN_OPTS='-Xmx620m'; .\mvnw.cmd -o -pl backend/services/agent-integration -am test "-Dmaven.compiler.useIncrementalCompilation=false" "-Dmaven.antrun.skip=true" "-Dtest=AgentRunRequirementAcceptanceTests,AgentRunHttpTests,AgentRunClosureTests,AgentRunLifecycleTests" "-Dsurefire.failIfNoSpecifiedTests=false"
Push-Location frontend
node --test scripts/test-quality-workspace.mjs scripts/test-quality-plan-link.mjs scripts/test-quality-reservation-source.mjs scripts/test-quality-run-link.mjs
node_modules/.bin/eslint.cmd src/components/business/ms-execution-progress/index.vue src/views/quality/Overview.vue src/views/execution/runs.vue e2e/quality-run-link.spec.ts
node_modules/.bin/stylelint.cmd src/views/quality/Overview.vue src/views/execution/runs.vue
$env:MS_QUALITY_HISTORY='local-first'
# 与 19:27 的 MS_QUALITY_PROJECT、MS_QUALITY_ORG、PW_BASE_URL、PW_STORAGE_STATE 一起使用
node_modules/.bin/playwright.cmd test e2e/quality-run-link.spec.ts --reporter=list --output=../.build/live/test-results
Pop-Location
```

20:06 真实响应复核。两条浏览器用例通过，但单独检查已授权任务的恢复响应仍为 403。原因是 AgentExecutionProgressService 对网页读取调用只能识别 MCP Token 的 getPersonalTask。按项目 READ、Shiro 已登录身份及本人、PERSONAL_MCP、EXTERNAL_MCP_AGENT 进行网页 GET 与 events 核验，保持原 Token 路径、租约及写操作不变。补充本人 200、他人/越项目/错误来源拒绝测试，不以抽屉打开替代进度服务验证。

20:14 自动审批拒绝了停止旧体验 Java、重打包、重启并执行浏览器的一体命令，返回 blocked by policy，未停止旧应用。不重试该停止动作。原 15176/18182 进程 27120 继续运行，旧包虽能看失败明细，本人恢复读取仍为 403。另用独立端口和全新本机库验证最新服务。仅对 backend/services/agent-integration 运行离线 Maven package，用构建出来的模块替换本机验证副本 .build/owner/owner.jar 中同名依赖并逐字节比对，旧包不改。独立验证 UI 15276，服务 18282，健康 17272，数据库 13479。两套实例不共用数据库、凭证和登录态。勿再新开应用，勿在这两套之外运行联调。完整后端 7 组运行与进度测试 116/116，前端生产构建、类型、lint、路由、契约、权限脚本通过。

```powershell
$env:MAVEN_OPTS='-Xmx620m'; .\mvnw.cmd -o -pl backend/services/agent-integration -am test "-Dmaven.compiler.useIncrementalCompilation=false" "-Dmaven.antrun.skip=true" "-Dtest=PersonalProgressReadTests,AgentExecutionProgressServiceTests,ExecutionCompositionProgressTests,AgentRunRequirementAcceptanceTests,AgentRunHttpTests,AgentRunClosureTests,AgentRunLifecycleTests" "-Dsurefire.failIfNoSpecifiedTests=false"
$env:MAVEN_OPTS='-Xmx900m'; .\mvnw.cmd -o -pl backend/services/agent-integration -am package "-Dmaven.compiler.useIncrementalCompilation=false" "-DskipTests" "-DskipAntRunForJenkins=true" "-Dmaven.antrun.skip=true"
```


20:16 独立实例浏览器 2/2 通过，首条明确断言本人进度 HTTP 200、revision 0、未决列表空，按正确任务 ID 读取。失败尝试详情按尝试 ID 读取，刷新后保留失败原因，缺失或重复指定的运行不会打开其他记录。第二条显式注入 403 验证不影响已授权的步骤展示。数据库 219 个迁移记录，原生应用 17272 readiness UP。仅此实例已包含最新的个人进度读取。旧版 15176 仍用于 CSV、预约等已有数据回归。两个实例均为本地测试资源。无在途构建。未提交、未发布。

```powershell
$env:MS_QUALITY_HISTORY='local-first'; $env:MS_QUALITY_PROJECT=Get-Content .build/owner/project; $env:MS_QUALITY_ORG='100001'; $env:PW_STORAGE_STATE=(Resolve-Path .build/owner/state.json).Path; $env:PW_BASE_URL='http://127.0.0.1:15276'; Set-Location frontend; node_modules/.bin/playwright.cmd test e2e/quality-run-link.spec.ts --reporter=list --output=../.build/owner/test-results
```

接续建议：按产品 §5–7 检查 Q07/Q08 外部引擎证据归档与回读。先核查已有运行档案和审批校验，避免凭上传数据直接认定业务通过。无隔离授权不运行真实压测或实际 Apifox 场景。保留 .build/night-files.sha256 为本轮文件哈希清单。

## 20:18 Q07 本地结果留存

| 需求 | 入口 | 实现与权限 | 数据及配置 | 验证 |
| --- | --- | --- | --- | --- |
| Apifox 已执行但终端回显丢失，禁止盲重试 | msp apifox status/result → 质量工程证据分析 | 复用 run 的审批哈希，工作目录及 MS_PROJECT_ID。status/result 只读，不依赖执行器，不读取 Token，不连接网络。仅 result 产生现有 /ai/quality/evidence 接受的摘要 | 私有目录已有 .started 一次性意图，新增脱敏回执及摘要校验。旧意图仍锁定。无平台迁移，不自动更新业务结论 | 真 CLI 回环、项目错配、断电缺回执、失败保留、审批轮换、重复请求、篡改、拒绝原始报告、网页兼容 |


20:26 Q07 单机 CLI 运行回执通过本地真实 Apifox 引擎回放。156 项 Node 测试通过，独立实例 15276 三项浏览器回归通过。已验证标准输出丢失后仅凭 result 重读原摘要，目标仅接收 1 次请求，HTTP 200、业务码不符、零断言分别显示。status/result 不读取平台令牌，不写平台。使用审批哈希配对同机意图与回执、字段白名单、完整性摘要，不提供可信来源签名。

| 需求 | 入口 | 实现 | 数据与权限 | 验证 |
| --- | --- | --- | --- | --- |
| Q08 复核离线 JMeter 记录 | msp jmeter evidence → 证据分析 | JTL 输出仅 timeStamp/elapsed/success，复用已完成结果校验和网页 /ai/quality/evidence | 仅本机已完成、确认退出、文件摘要一致的固定 SleepTest 记录，不读取用户 JMX，不登记计划 | 拒绝未完成及篡改；只输出三列；真实浏览器验证十份采样及分位数 |

## 12 月 16 日 08:57 夜间收尾

终端连接在 12 月 15 日 20:26 左右中断，.build/jmeter-mcp.log 为 0 字节。恢复时已是次日 08:55，未发现中间持续开发的可核实记录，无法确认中断根因。已删除本次自动化，未再开启新功能。仅重跑中断的验证并整理证据。

- Q07/Q08 改动位于 metersphere-mcp/src/cli.ts、engines/apifox.ts、engines/jmeterOffline.ts、对应测试、README 和 frontend/e2e/quality-apifox.spec.ts。已增加 msp jmeter evidence <uuid-v4>。仅从本机固定 SleepTest 的已完成结果按原始摘要及统计信息核查后输出 timeStamp、elapsed、success，不读取用户脚本。CLI 已测试，未将这条新导出命令串到浏览器验证。
- 收尾在 metersphere-mcp 运行 npm.cmd test（MS_JMETER_HOME 指向 5.6.3、MS_APIFOX_CLI_ENTRY 指向本机已校验入口，路径见 19:27），包含 tsc、真实本地回环 Apifox 和固定 JMeter SleepTest，156 项通过、0 跳过，见 .build/morning-verify.log。git diff --check 通过。两套本机就绪检查 UP，仅 15276 包含最新本人进度读取后端。
- 前面各轮的后端定向测试、30 项组件脚本、6 项主体验库和 3 项独立库浏览器测试是分批验证，不能累加成同一版本的全量验收。当前独立工作树未提交、未推送、未部署。文件清单见 .build/night-files.sha256。
- 剩余为跨引擎统一调度和可信归档、审批与停止核实、业务 CI、真实 Apifox、隔离性能环境、小程序工程及真机、43 条业务回放与 100 倍目标测量、最终整体验证和独立审查。Docker 镜像按要求不构建，未验收容器和外部环境。
