# 跨项目用例库与 AI 复用 · 开发草稿

2026-12-16 用户调整优先级。平台暂对应组织内的业务系统，模块沿用系统模块树，一个资产保留一个系统归属，项目目录记录来源。项目副本独立修改，源资产保留。历史项目经已有授权同步进入目录，不自动全量写入。

|需求|入口|实现|接口|数据与配置|验证|
|---|---|---|---|---|---|
|平台与模块沉淀|测试资产 → 用例资产 → 跨项目用例库|SystemCaseAssets，批量分类，待人工分类|GET /case-asset/systems，POST /case-asset/system-classification|复用 functional_business_system、functional_system_module|多目录、同名模块、未归类|
|新项目复用|测试用例 → 从用例资产导入|CaseAssetSelector，按平台、具体模块、关键词查找，显示项目目录，跨页选择|POST /case-asset/case/page、/case-asset/import/project，查询任务结果|沿用原血缘、幂等键，默认跳过|真实检索、导入、核对来源|
|AI 查重与执行|原生 MCP、Node|见同目录 ai-reuse、ai-guard 草稿|沿用角色与项目白名单|无需新增 Scope|工具测试|
|自动采集提交|CI|见 ci-manifest 草稿|沿用白盒清单|不修改流水线|本地 Git 测试|

平台筛选遵守资产读取和目录可见性；服务端校验当前组织、模块归属、目标项目与场景。目录失败允许重试，不将失败当空结果；忽略过期请求。无权限不得放宽过滤。分类不复制资产。约束 JMeter 为脚本存储与调用，Apifox 为接口执行方，MSP 负责中转、用例与结果保存，不新增执行引擎。
## 本机验证记录

本地 15276 提供本轮前后端联调，15176 做导入回归，二者数据库独立。预览需要登录。手动按项目目录同步历史资产，再按平台和模块归类。项目目录不是原业务项目的实时镜像，检索范围是已进入组织资产库的用例。选择父模块时按该模块精确匹配，不递归汇总子模块。不同平台共享的场景暂不支持一个资产多归属。

### 从复用到执行

1. 用 metersphere.case_asset.manage 的 reuse_search 查平台、模块和关键词，取候选的 id 和 catalogId。查不到时还要检查待人工分类、历史项目同步和目录名称。不能仅凭名称判定相同。
2. 用 case_detail 核对前置、步骤及预期。隔离样例中，100 分和 99 分都用来兑换 100 分礼品，一个应扣至零，一个不应扣分。保留为两条边界用例。通过新项目导入时默认跳过重名，单独核对同名异义，勿直接覆盖。
3. 关联测试计划后，用 metersphere.data_asset.manage 的 plan_requirements 逐页查询至 hasMore 为 false。核对用例修订、固定数据版本与数量。UNDECLARED 表示没有数据声明，不表示无需数据。STALE_CASE 和 STALE_VERSION 需重新核对绑定。可复用声明不能证明测试账号余额真实或已占用。
4. Node MCP 调用 contract_v2 核对前置和每步预期。两个 TEXT 用例均返回 VERIFY_CASE_PREREQUISITE 与 CLARIFY_CASE。执行门禁需要已有全局质量策略。仅在 15276 空白本地环境配置了隔离验证策略，含 1024 字节的证据参数，不能作为部署默认值。没有提交测试结论。
5. Node MCP 对 activity_append 连续、同一项目会话及步骤、指纹相同且无进展、30 秒内的已接受观察提供复查建议。页面变化、步骤切换、缺少指纹均不据此跨用例复用。未改浏览器宿主和真实数据，不自动造数。

### 本轮变更位置

- frontend/src 下的 views/test-asset/cases.vue、views/test-asset/components/SystemCaseAssets.vue、components/business/case-asset-selector/{directory.ts,index.vue}、views/case-management/caseManagementFeature/components/import/importFromDefaultModal.vue。浏览器测试在 frontend/e2e/{asset-remediation,quality-case-library}.spec.ts。
- backend/services/agent-integration 下的 CaseAssetManagementMcpService、CaseAssetManagementMcpTools、DataAssetMcpTools、AgentDataAssetMcpWriteService 及 CaseAssetManagementMcpServiceTests、DataAssetMcpRoutingTests。复用原计划数据服务，没有新表。
- metersphere-mcp/src 下的 tools/{caseAssets,dataAssets,executionPackages,executionFlow}.ts、executionHints.ts 和 test/{case-assets,globalAssets,executionHints}.test.mjs。
- backend/services/agent-integration/WhiteboxManifest.py、scripts/test_quality_whitebox_manifest.py、docs/implementation 下的 quality-whitebox-ci、ci-manifest-20261216、ai-guard-20261216、ai-reuse-20261216 和本文。

### 执行命令与结果

- 仓库根执行 python -B scripts/test_quality_whitebox_manifest.py -v 通过 11 项。git diff --check 通过。
- metersphere-mcp 下 npm.cmd test 执行编译和 160 项测试，全部通过。
- frontend 下 npm.cmd run type:check、改动文件 ESLint、选择器和系统目录 Stylelint、node scripts/verify-api-contracts.mjs、node scripts/verify-permission-resource-coverage.mjs、node scripts/verify-route-tabs.mjs 通过。生产打包 node_modules/.bin/vite.cmd build --config ./config/vite.config.prod.ts --outDir ../.build/library-dist 通过，仍有既有依赖 eval 和分块警告。
- Maven 定向测试 39 项通过。第二次打包时 Windows 锁定了本机隔离进程正在使用的 jar。核实并停止该进程后以独立副本启动，重新打包通过。PowerShell 命令如下。

~~~powershell
.\mvnw.cmd -o -pl backend/app -am package "-Dmaven.compiler.useIncrementalCompilation=false" "-Dmaven.antrun.skip=true" "-DskipAntRunForJenkins=true" "-Dtest=CaseAssetServiceTests,CaseAssetSystemServiceTests,CaseAssetSystemPageTests,CaseAssetManagementMcpServiceTests,DataAssetMcpRoutingTests,DataAssetMcpToolsTests,PlanRequirementServiceTest" "-Dsurefire.failIfNoSpecifiedTests=false"
.\mvnw.cmd -o -pl backend/app -am package "-Dmaven.compiler.useIncrementalCompilation=false" "-Dmaven.antrun.skip=true" "-DskipAntRunForJenkins=true" "-DskipTests"
~~~

- 本地数据库 metersphere_version 最新记录 3.7.2.195，失败数 0。curl.exe -fsS http://127.0.0.1:17272/actuator/health/readiness 返回 UP，17172 也返回 UP。node .build/owner/test4-policy.cjs 在本机专用环境进行真实 Node 和原生 MCP 调用，返回 2 条候选、两个不同的目录、两条数据未声明，逐条核对前置和预期字段存在，撤销临时令牌。该脚本与登录状态仅保留在本机忽略目录，禁止对业务环境执行。
- 浏览器真实导入首次创建 2 条，重复时跳过 2 条，数据库来源记录仍为 2 条。修正反馈后再次验证跳过提示。另两项目录模拟回归补齐登录和项目上下文后通过。本机已有专用样例和登录态时使用以下命令。

~~~powershell
$env:PW_BASE_URL='http://127.0.0.1:15176'
$env:MS_LIBRARY_SOURCE_IDS=((Get-Content .build/live/lib-acase,.build/live/lib-bcase) -join ',')
$env:MS_QUALITY_PROJECT=Get-Content .build/live/project
$env:PW_STORAGE_STATE=(Resolve-Path .build/live/state.json).Path
Set-Location frontend
node_modules/.bin/playwright.cmd test e2e/quality-case-library.spec.ts --reporter=list
Remove-Item Env:PW_STORAGE_STATE
node_modules/.bin/playwright.cmd test e2e/asset-remediation.spec.ts -g 'MSP38 project/system|MSP38 directory editor' --reporter=list
~~~

按用户要求不执行 Docker 镜像构建。未部署或启动测试环境容器，未做正式验收。未连接实际业务 CI、Apifox 项目或 JMeter 压测目标，未修改历史项目与生产库。真实外部验证需要对应隔离资源、选定的流水线和部署通知，不能把本机结果当作提效倍数。
