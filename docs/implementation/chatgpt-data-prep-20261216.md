# ChatGPT 直接执行与前置数据准备 · 开发草稿

|需求|入口|实现|服务端|数据与配置|验收|
|---|---|---|---|---|---|
|不创建任务即可理解用例并准备数据|ChatGPT 原生 MCP、Node MCP 与 CLI|contract_v2、executionHints、cli|AgentDirectExecutionTools → AgentDirectExecutionService → PlanRequirementService|沿用 Token、现有角色、用例和可选计划|无计划、文本用例、无声明、跨项目和过期声明|
|AI 自主操作前端或使用已授权的业务库工具|同一响应的准备建议|按现有权限检查数据并计算缺口，缺工具时停止|复用用例契约和计划数据|不存数据库凭据，不提供任意 SQL 接口|先复用，验证环境和数量，防止重复创建|
|预编排接口批量创建|Node MCP 直接预览、确认、查询|本地受信任的审批文件和幂等回执|MSP 复核身份、契约与有效计划，业务接口负责创建和独立查询|审批绑定项目、操作者、环境、场景、用例、需求与数量，密钥不通过 AI 传递|审批失效、并发、部分成功、未知结果和越权不允许重发|

不新增网页、表、Token Scope 或模型配置。已有 Apifox 只读运行器不变。业务工具的写入权限、确认、数据归属和清理仍由执行环境控制。不能把外部工具的能力当作平台内置能力。
## 本轮实现与验证

原生 MCP 的 contract_v2 支持可选 dataCheck。没有库存观测时不计算缺口，reserved=0 才表示已核实为空。原生返回 AGENT_REPORTED 和 dataVerified=false。多需求、过期绑定与不支持的用例先核对。Node 新增 prepare_data，plan 会对预留记录引用去重，使用同一原生接口核对计算结果。批量接口对身份和场景复核后，按未满足数量发起一次 POST。请求超时、部分成功或预留集合变化时只对账。外部工具仍负责业务验证和清理。

|分层|改动文件|
|---|---|
|原生 MCP|AgentDirectExecutionTools.java、AgentDirectExecutionService.java、AgentDirectExecutionTests.java|
|Node MCP 与 CLI|metersphere-mcp/src/index.ts、client.ts、cli.ts、executionHints.ts、tools/executionPackages.ts、tools/prepareData.ts|
|测试与说明|metersphere-mcp/test/prepareData.test.mjs、metersphere-mcp/README.md、本记录|

### 实际执行命令

在独立工作树根目录执行。定向 Maven 9 + 86 项通过，应用打包成功。Node 编译和 176 项测试通过，含 6 项新测试。git diff --check 通过。本机存量迁移失败记录为零，Java 进程就绪状态 UP。

~~~powershell
$env:MAVEN_OPTS='-Xmx900m -XX:ActiveProcessorCount=3'; .\mvnw.cmd -o -pl backend/app -am package "-Dmaven.compiler.useIncrementalCompilation=false" "-Dmaven.antrun.skip=true" "-DskipAntRunForJenkins=true" "-Dtest=CaseAssetServiceTests,CaseAssetSystemServiceTests,CaseAssetSystemPageTests,CaseAssetManagementMcpServiceTests,DataAssetMcpRoutingTests,DataAssetMcpToolsTests,PlanRequirementServiceTest,QualityEvidenceTests,QualityEvidenceWritebackTests,WhiteboxServiceTest,AgentDirectExecutionTests,AgentMcpStreamableServiceTests" "-Dsurefire.failIfNoSpecifiedTests=false"
Push-Location metersphere-mcp
npm.cmd test
Pop-Location
git diff --check
curl.exe -fsS http://127.0.0.1:17272/actuator/health/readiness
python .build/owner/db.py "select count(*) from metersphere_version where success=0"
node .build/owner/login.cjs
node .build/owner/routes.cjs
~~~

本机忽略目录中的最后三个脚本依赖专用隔离实例和夹具，不随代码提交。通过真实 Node stdio MCP 客户端、本机 MSP、短期 Token 和已有 STEP 用例验证。目标数量 5 是隔离演练输入。业务侧使用专门的回环页面、SQLite 内存库和回环 HTTP 场景。初次页面响应缺少 UTF-8 声明导致按钮定位超时，补齐样例响应头后重跑通过。Chromium 新增 1 条，参数化事务新增 1 条，接口补 3 条，重复提交同一确认后实际 POST 共 1 次，独立查询和数据库均为 5 条，临时令牌撤销成功。该演练验证通信、去重和数量计算，未验证真实业务规则或模型自主选择路径的准确率。

### 未覆盖范围

没有修改网页、数据库表或部署配置。沿用已有前端，本轮未重复运行网页全量构建和回归。需要复核时在 frontend 执行 npm.cmd run type:check 和 npm.cmd run build。未执行全量 Maven verify，可在独立测试环境运行 .\mvnw.cmd -pl backend/app -am verify。按用户要求不执行 Docker 镜像构建。没有部署或启动测试环境容器，不做正式验收。未接入真实数据库或实际 Apifox 写场景，没有验证线上权限和外部告警。需具备批准的测试环境、现成业务场景和独立验收条件才能做业务侧验证。尚未独立送审或提交。
