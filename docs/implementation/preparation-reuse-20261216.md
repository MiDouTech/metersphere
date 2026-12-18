# 数据准备经验与路径选择 · 开发草稿

|需求|用户入口和客户端|后端|数据与配置|验证|
|---|---|---|---|---|
|保存已回查的准备经验|Node MCP 记忆工具、测试资产 → 公共配置|shared_configuration.save → SharedConfigurationService|沿用组织、加密存储、版本和审计。保留适用条件、操作、验证、清理说明及耗时估计|未确认、脱敏、冲突、历史版本|
|跨项目复用场景|原生 contract_v2 与 Node prepare_data|AgentDirectExecutionService → SharedConfigurationService|组织内按平台、模块、用途、环境与方式匹配。只共享逻辑场景编号|跨项目、环境隔离、过期、禁用和无权限|
|按本次缺口推荐路径|ChatGPT 在 dataCheck 提供现有工具能力|同一只读请求|按可用能力、数据量、估计耗时过滤排序。没有有效经验则保留人工判断|不确定库存、无缺口、不可用工具、同成本、超限|
 
不创建自动执行任务，不新增模型服务、表或 Token Scope。经验来自操作者回报，不能用作授权、当前库存或测试通过证据。跨项目的业务数据与请求回执保持隔离。确认前不写入，批量执行继续要求目标项目本次审批。
## 实现与定位

- 后端 agent-integration 下的 PreparationRecipe.java 解析受限字段、校验并排序。SharedConfigurationService.java 按组织和环境精确读取当前普通配置，沿用授权、加密及版本控制。AgentDirectExecutionService.java 和 AgentDirectExecutionTools.java 将其接到有缺口的 contract_v2。测试见 SharedConfigurationServiceTests.java。
- metersphere-mcp 下的 src/index.ts、src/tools/preparationRecipe.ts、src/tools/executionPackages.ts、src/tools/prepareData.ts 实现关键词发现、确认保存、候选校验和批量审批绑定。test/preparationRecipe.test.mjs 和 test/prepareData.test.mjs 包含失败及防重发测试。参数与使用方式见 README.md。
- 页面沿用 frontend/src/views/test-asset/shared-configuration.vue 和组件 SharedConfigurationVersions.vue。直接进入 /test-assets/configuration，点击版本后跳转 /test-assets/versions。未改网页代码或表结构。

## 验证记录

从独立工作树根目录运行。Maven 定向测试 9 + 112 项、应用打包、Node 编译与 182 项测试通过。既有数据库失败迁移记录 0。17272 就绪状态 UP。本机脚本依赖忽略目录中的隔离夹具，不提交登录态或密钥。

~~~powershell
$env:MAVEN_OPTS='-Xmx900m -XX:ActiveProcessorCount=3'; .\mvnw.cmd -o -pl backend/app -am package "-Dmaven.compiler.useIncrementalCompilation=false" "-Dmaven.antrun.skip=true" "-DskipAntRunForJenkins=true" "-Dtest=CaseAssetServiceTests,CaseAssetSystemServiceTests,CaseAssetSystemPageTests,CaseAssetManagementMcpServiceTests,DataAssetMcpRoutingTests,DataAssetMcpToolsTests,PlanRequirementServiceTest,QualityEvidenceTests,QualityEvidenceWritebackTests,WhiteboxServiceTest,AgentDirectExecutionTests,AgentMcpStreamableServiceTests,SharedConfigurationServiceTests,SharedConfigurationMcpToolsTests" "-Dsurefire.failIfNoSpecifiedTests=false"
Push-Location metersphere-mcp
npm.cmd test
Pop-Location
git diff --check
python .build/owner/db.py "select count(*) from metersphere_version where success=0"
curl.exe -fsS http://127.0.0.1:17272/actuator/health/readiness
node .build/owner/login.cjs
node .build/owner/recipe.cjs
node .build/owner/recipe-ui.cjs
~~~

1. 首次保存收到 CONFIGURATION_KEY_UNAVAILABLE。核实隔离库无历史配置版本后，生成仅供此本机实例使用的独立密钥，使用当前 Windows 用户加密保存在忽略目录。没有替换真实环境的密钥。运行中的实例通过环境变量读取。重启此实例须复用同一密钥，勿重新生成。客户端保留错误类别和安全追踪编号。
2. 真实 stdio MCP 客户端连接本机 MSP。专用项目 A 保存三类经验，项目 B 按关键词检索。UI 的估算为 1+8n，数据库为 8+3n，批量为 15+n。三种能力都可用时，缺口 1、2、5 分别推荐 UI、数据库和批量。更换环境返回无匹配，库存充足不查询经验。其他组织隔离由后端集成测试覆盖。
3. 场景版本从 1 更新到 2 后，绑定旧版本的创建操作在 POST 前被拒绝。目标项目重新绑定版本并预览，浏览器新增 1 条、参数化事务新增 1 条、批量补 3 条，重复确认后仍只收到 1 次 POST。数据库回查合计 5 条，临时令牌已撤销。业务侧使用回环页面、SQLite 内存库与本机接口。未验证真实业务库、线上 Apifox 或真实模型的自主决策准确率。
4. 浏览器验证初次按弹窗查找版本超时，按真实页面跳转重跑，观察到公共配置列表三种方式和批量场景两版记录。该测试读取真实本机 MSP。

按用户约定不执行 Docker 镜像构建。没有部署或启动部署容器，正式验收等待部署通知。未重复全量前端构建与全项目回归，完整回归可在独立环境执行 .\mvnw.cmd -pl backend/app -am verify 及 frontend 下 npm.cmd run type:check、npm.cmd run build。未引入外部告警平台。当前差异未送审、未提交。
