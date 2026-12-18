# 用例资产与分支精简 · 开发追踪草稿

|需求|入口|前端|服务端|数据与配置|验证|
|---|---|---|---|---|---|
|缩短找用例的路径|测试资产 / 用例资产 / 项目目录|cases.vue、CaseAssetBatchActions|case-asset/catalog/page、case/page|沿用组织权限与源目录|桌面、窄屏、搜索、筛选、批量|
|收起历史失败、清除提醒、保留重试|项目目录 / 同步记录|CaseAssetSync.vue|catalog/backfill/latest、backfill/{jobId}、retry、目录 sync-status 与失败项|本机按组织、用户、任务及完成时间记录关闭，不删共享审计|长消息、重载、新任务、失败恢复、只读|
|减少页面耦合|同步记录按需读取|目录翻页不再请求同步明细|沿用源接口|无新服务、无迁移|请求计数、过期响应、不可用存储|
|性能、AI 和历史代码清理|执行证据、MCP、历史入口|见同目录 jtl-local、ai-flow、prune 草稿|沿用现有链路|无新增监控配置|专项测试和构建|

分支基点 d5e4e58c2d 与本地 metersphere/main 相同。保留原业务能力、角色、重试、权限和接口兼容。运行中禁止重复提交。用例 ID 和来源按需展开。切换组织、账号或离开时废弃旧响应。质量工作台 Overview.vue 删除重复导航，复用顶部现有权限路由和运行列表。白盒 Whitebox.vue 仅在主动导入时显示核对字段，保留 /ai/whitebox 的提交、身份及文件匹配校验。用 quality-workspace、quality-whitebox 验证。

## 本机验证与边界

- 统一预览在本机 15276，服务就绪探针 17272。15176 为另一个用例导入回归沙箱。使用独立数据库、测试账号和本机登录态。未改业务环境，未提交、推送。两次本地打包后以前端修订 msp-20261216-focus2 为准。
- 历史同步失败仅显示“有失败项”。点击“同步记录”可以展开项目、重试或清除本次提醒。清除作用于当前浏览器、账号、组织、任务和完成时间，保留共享记录。禁止浏览器存储时仅当前页面有效。列表默认隐藏目录编号、长用例 ID、建立方式、标签、更新人及时间。目录编号可悬停查看。勾选后显示批量操作，批处理任务结果仍可单独进入。未改变目录归属。
- 用例列表的查询不再串行等待当前目录的 sync-status 和 sync-failures。前端 cases.vue 与 CaseAssetBatchActions.vue 调整布局，CaseAssetSync.vue 单独负责同步状态、重试、清除提醒和轮询。featureCase.ts 补齐返回的任务时间类型。历史同步接口仍为 GET /case-asset/catalog/backfill/latest 和 GET /case-asset/catalog/backfill/{jobId}，启动、重试沿用 POST /case-asset/catalog/backfill 和 POST /case-asset/catalog/backfill/{jobId}/retry。
- Overview.vue 删去 9 个重复导航卡片，改用原有菜单。Whitebox.vue 折叠人工导入和技术标识；导入时仍需要独立核对基线，未自动访问 CI。对应 e2e/quality-workspace.spec.ts、quality-whitebox.spec.ts、asset-remediation.spec.ts 调整或新增回归。
- 其他改动详见 [前端历史代码清理](prune-20261216.md)、[JTL 诊断](jtl-local-20261216.md)、[11 份 JTL 实测](jmeter-result-review-20261216.md) 和 [AI 执行辅助](ai-flow-20261216.md)。新增 Node 预览需主动传 previewCount，最多三条，底层按条鉴权查询。真实两条候选均回传前置、操作和预期。两条无绑定的计划数据都提示核实前提，dataVerified 为 false。未自动修改账号余额、占用测试数据、接管外部浏览器或把建议写成测试结论。重复观察的优化效果尚无真实任务对照统计。
- 当前批次未新增数据库迁移。沙箱 metersphere_version 末条版本 3.7.2.195，失败记录为 0。按要求不做 Docker 镜像构建，未在测试环境启动容器或进行正式验收。尚无用户部署通知。应用以本地 Java 进程启动，不能据此判断容器运行状态。未配置外部监控或告警，未向任何业务系统发起压测。

## 已运行的验证命令

仓库根运行 Maven 定向测试和打包，9 + 55 项通过。测试范围限下列类。命令在独立工作树运行。

~~~powershell
$env:MAVEN_OPTS='-Xmx900m -XX:ActiveProcessorCount=3'; .\mvnw.cmd -o -pl backend/app -am package "-Dmaven.compiler.useIncrementalCompilation=false" "-Dmaven.antrun.skip=true" "-DskipAntRunForJenkins=true" "-Dtest=CaseAssetServiceTests,CaseAssetSystemServiceTests,CaseAssetSystemPageTests,CaseAssetManagementMcpServiceTests,DataAssetMcpRoutingTests,DataAssetMcpToolsTests,PlanRequirementServiceTest,QualityEvidenceTests,QualityEvidenceWritebackTests,WhiteboxServiceTest" "-Dsurefire.failIfNoSpecifiedTests=false"
git diff --check
curl.exe -fsS http://127.0.0.1:17272/actuator/health/readiness
~~~

metersphere-mcp 下 npm.cmd test 编译并通过 164 项。本机根目录 node .build/owner/focus.cjs 验证真实 MCP 预览与数据检查，临时 Token 已撤销。python .build/owner/jtl-check.py 与 node .build/owner/jtl.cjs 将原 JTL 仅提取五列后在本机逐文件核算。本机辅助脚本留在忽略目录，不附带账号或登录态。

frontend 下执行下列检查。定向脚本 30 项，接口契约、权限覆盖、路由、变更文件 ESLint 与 Vue 样式检查以及生产构建通过。构建日志仍有已有组件 eval、依赖拆包和产物大小提示。

~~~powershell
npm.cmd run type:check
node scripts/verify-api-contracts.mjs
node scripts/verify-permission-resource-coverage.mjs
node scripts/verify-route-tabs.mjs
node --test scripts/test-quality-workspace.mjs scripts/test-quality-plan-link.mjs scripts/test-quality-reservation-source.mjs scripts/test-quality-run-link.mjs
node_modules/.bin/eslint.cmd src/views/test-asset/cases.vue src/views/test-asset/components/CaseAssetSync.vue src/views/test-asset/components/CaseAssetBatchActions.vue src/api/modules/case-management/featureCase.ts e2e/asset-remediation.spec.ts e2e/quality-workspace.spec.ts
node_modules/.bin/stylelint.cmd src/views/test-asset/cases.vue src/views/test-asset/components/CaseAssetSync.vue src/views/test-asset/components/CaseAssetBatchActions.vue src/views/quality/Overview.vue src/views/quality/Whitebox.vue
$env:NODE_OPTIONS='--max-old-space-size=6144'
node_modules/.bin/vite.cmd build --config ./config/vite.config.prod.ts --outDir ../.build/final-dist
~~~

浏览器验证只在本机隔离样例运行。用例目录 6 项基于模拟响应，包含截图中长错误、刷新清除、再次失败、重试、目录切换和窄屏操作。导入、JTL、白盒及顶部导航的 4 项使用真实本地后端。最初工作台回归脚本按旧卡片的链接角色查找入口而失败，改为点击顶部现有入口后复测通过。

~~~powershell
$env:PW_BASE_URL='http://127.0.0.1:15176'
node node_modules/@playwright/test/cli.js test e2e/asset-remediation.spec.ts -g '历史失败|目录不常驻|case toolbar|MSP38 project/system|MSP38 directory editor|blank catalog' --timeout=45000 --reporter=list
$env:MS_QUALITY_ORG='100001'
$env:MS_LIBRARY_SOURCE_IDS=((Get-Content ../.build/live/lib-acase,../.build/live/lib-bcase) -join ',')
$env:MS_QUALITY_PROJECT=Get-Content ../.build/live/project
$env:PW_STORAGE_STATE=(Resolve-Path ../.build/live/state.json).Path
node node_modules/@playwright/test/cli.js test e2e/quality-case-library.spec.ts --reporter=list
$env:PW_BASE_URL='http://127.0.0.1:15276'
$env:MS_QUALITY_PROJECT=Get-Content ../.build/owner/project
$env:PW_STORAGE_STATE=(Resolve-Path ../.build/owner/state.json).Path
$env:MS_QUALITY_CI_FIXTURE=(Resolve-Path ../.build/whitebox-ci-l795pnwy).Path
node node_modules/@playwright/test/cli.js test e2e/quality-jtl.spec.ts e2e/quality-whitebox.spec.ts e2e/quality-workspace.spec.ts -g 'JTL|白盒测试拒绝|质量工作台从计划统计' --timeout=65000 --reporter=list
~~~
