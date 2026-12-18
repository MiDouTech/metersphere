# 用例执行前检查 · 开发草稿
|需求|入口|客户端实现|后端接口|数据与配置|验证|
|---|---|---|---|---|---|
|一次读取指定计划中单条用例的前置、操作、预期和数据缺口|原生与 Node MCP functional.execution.contract_v2|executionPackages.ts、executionHints.ts|AgentDirectExecutionTools → AgentDirectExecutionService → PlanRequirementService|复用现有用例、计划有效关系、数据声明和全局质量策略|不传计划兼容，计划越界、未绑定、版本过期、查询上限|
|命令行只读检查|msp test prepare --case ID，可选 --plan ID|cli.ts|相同的 contract_v2|复用当前 MCP 身份和项目白名单，可用 MS_TEST_PLAN_ID|拒绝非法参数、身份错配、错误脱敏、缺字段禁止放行|

不新增网页、表或 Token Scope。计划限定后，不回退到无计划或其他项目。只读返回声明，不代替账号占用、实时状态、步骤执行或结论。命令行只输出核对摘要，业务正文由原生或 Node MCP 在授权上下文中读取。
## 验证记录

开发分支 codex/msp-quality-rebuild-20261215。前端页面沿用现有用例和计划，新增入口只在 CLI、Node MCP 和原生 MCP。单条查询在 SQL 分页前按 caseId 过滤，原分页接口不变。口令角色、项目、计划有效关联、数据资产读取权限都要校验。已声明可复用的数据仍需要检查当前环境、库存与占用。执行时仍使用原始步骤和冻结哈希，准备命令不写入结果。

|隔离验证|实际结果|
|---|---|
|原生及 Node MCP 读取计划内两条 TEXT 用例|每次仅返回所选一条的声明，均为 UNDECLARED。文本保留，Node 建议提取步骤供复核，不自动转成可提交的 STEP|
|CLI 同两条用例，分别省略计划、指定正确计划、指定不存在的计划|前两种退出 3，给出 CLARIFY_CASE 和 DRAFT_STEPS_FROM_TEXT_FOR_REVIEW。第三种退出 1 并返回 PLAN_REQUIREMENT_NOT_ACCESSIBLE|
|通过现有接口创建独立 STEP 样例，核对计划关系|无计划退出 0，下一步 VERIFY_DATA_BEFORE_ACTION。指定同项目未关联的计划退出 1。通过 MS_TEST_PLAN_ID 指定已关联的计划退出 3，下一步 CHECK_PREREQUISITE_WITHOUT_ASSUMING_DATA。没有把未声明当作不需要|
|另一项目的 13 条历史 STEP 样例|首次脚本沿用了原隔离项目 ID，13 条跨项目读取均被拒绝。改为用例所属项目及其专用临时令牌后，11 条提示核对数据、2 条提示澄清。未修改角色或放宽权限。新建专用样例请求显式携带 requestId 后取得 ID，首次未带 requestId 时未取得可用 ID|
|本地数据库与服务|存量 MySQL 迁移失败记录 0，新包本机 17272 就绪 UP。本轮没有新建表。检查用的临时令牌均返回撤销成功码 100200，保留隔离计划与用例|

在独立工作树根目录运行。后端两组定向测试 9 + 85 项，失败、错误和跳过均为 0，应用打包成功。Node 包含编译与 170 项测试，全部通过。原生接口、CLI 和 Node 包在 15276 环境交叉核对。下列本机脚本依赖忽略目录中的测试夹具、登录态与现成服务，只能在该隔离环境使用，不包含在提交内。

~~~powershell
$env:MAVEN_OPTS='-Xmx900m -XX:ActiveProcessorCount=3'; .\mvnw.cmd -o -pl backend/app -am package "-Dmaven.compiler.useIncrementalCompilation=false" "-Dmaven.antrun.skip=true" "-DskipAntRunForJenkins=true" "-Dtest=CaseAssetServiceTests,CaseAssetSystemServiceTests,CaseAssetSystemPageTests,CaseAssetManagementMcpServiceTests,DataAssetMcpRoutingTests,DataAssetMcpToolsTests,PlanRequirementServiceTest,QualityEvidenceTests,QualityEvidenceWritebackTests,WhiteboxServiceTest,AgentDirectExecutionTests,AgentMcpStreamableServiceTests" "-Dsurefire.failIfNoSpecifiedTests=false"
Push-Location metersphere-mcp
npm.cmd test
Pop-Location
curl.exe -fsS http://127.0.0.1:17272/actuator/health/readiness
python .build/owner/db.py "select count(*) from metersphere_version where success=0"
node .build/owner/prepare.cjs
node .build/owner/step.cjs
node .build/owner/step-plan.cjs
node .build/owner/history.cjs
git diff --check
~~~

其他隔离环境可设置已有的 MS_BASE_URL、MS_PROJECT_ID、MS_AGENT_TOKEN 后运行 `msp test prepare --case <用例ID> --plan <计划ID>`。不要把 Token 写入命令行或测试报告。

未运行全部后端模块的全量回归，定向打包选用了离线依赖并跳过 antrun。完整应用回归可在具备依赖的独立测试环境运行 `.\mvnw.cmd -pl backend/app -am verify`。按用户要求不执行 Docker 镜像构建。未启动部署容器，未进行正式环境验收。当前运行验证使用本机 Java 进程，未覆盖部署配置、外部系统、真实模型执行成功率、实时数据占用及页面读取减少幅度。独立审查和正式验收仍需另行记录。

## 本轮涉及的源码和测试

- 后端 agent-integration 下的 AgentDirectExecutionTools.java、AgentDirectExecutionService.java、PlanRequirementService.java、PlanRequirementServiceTest.java、AgentDirectExecutionTests.java。
- metersphere-mcp 下的 src/cli.ts、src/tools/executionPackages.ts、src/executionHints.ts、src/assetHints.ts、test/cli.test.mjs、test/executionHints.test.mjs、README.md。
- frontend/e2e/quality-case-library.spec.ts 覆盖跨目录导入。复跑方式见 portable-library-20261216.md。重复观察的测试范围见 observation-review-20261216.md。
- 前端清理和界面调整的两份独立候选补丁范围与测试结果见 review-slices-20261216.md。二者均不包含本次 AI 准备能力。
