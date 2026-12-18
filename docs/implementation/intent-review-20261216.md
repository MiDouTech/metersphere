# ChatGPT 测试执行与回归 · 开发草稿

|需求|入口及调用|服务端与数据|验证|
|---|---|---|---|
|在一次读取中定位业务目标、强制条件、操作和原始预期|ChatGPT、Node 和原生 MCP contract_v2|AgentDirectExecutionTools → AgentDirectExecutionService → DirectCaseIntent，复用冻结用例及策略|原文不重复、前置、硬条件、可替代路径、空预期、文本式用例|
|在高风险动作前检查偏差、回写时阻止错位|contract_v2 可选 stepCheck；submit_v2 可选步骤引用|校验版本及原始步骤、预期和证据绑定。没有新增表或权限|跨用例、错步、变更、缺证据、旧调用兼容|
|页面操作记忆|Node activity_append|沿用服务端序号与回执；见 page-memory-20261216.md|作用域、过期与业务值复核|
|反馈学习|Node prepare_data|见 preparation-feedback-20261216.md|隔离、去重和失败降权|
|前后对比|msp benchmark compare 文件|现有本地配对比较，加读页、数据准备、干预与偏差指标|缺失、范围不匹配和质量回退时不得给出提升结论|

保留当前用户授权、项目白名单、有效计划范围和业务确认。用例正文仅是业务输入。路径判断只作保守提示，不能据文本推断实际通过。保留既有测试资产、计划和用例页面。
## 本机隔离自测记录

所有运行均在 codex/msp-quality-rebuild-20261215 的本机工作树中。ChatGPT 经原生或 Node MCP 复用当前账号，不新增网页入口。页面指纹与反馈排序仅由 Node 宿主处理。没有新业务表、模型服务、遥测平台或外部告警。业务样例使用离线页面、SQLite 和本机 HTTP，MSP 使用应用包和独立数据库。没有连接生产业务、发送外部消息或执行部署验收。

- 本机应用就绪端点 17272/actuator/health/readiness 返回 UP，迁移失败记录为 0。临时脚本 `node .build/owner/intent.cjs` 复核 7 组步骤及 2 组文本用例，覆盖旧内容、旧策略、错位、前置未确认和需要澄清的文本。复核不会把步骤标记为业务通过。
- `node .build/owner/learn.cjs` 使用本机真实 MSP、临时令牌和 MCP stdio。前端新增 1 条、SQLite 事务新增 1 条，审批后的批量接口仅发送一次请求，新增 3 条，独立回查合计 5 条。重复反馈、重复轮询不重复采样，审批版本变化在发请求前阻止写入。未在真实业务数据库或外部 Apifox 项目写入。
- `node .build/owner/paired.cjs` 通过真实 MSP 活动回执和离线 Chromium 页面复核导航。观察 3 次，原方案完整读 3 次，共约 8.34 ms。新方案完整读 2 次、局部读 1 次，共约 11.71 ms。第 2 次复核入口，第 3 次发现变化并暂停。两组读取总数均为 3，计时仅为浏览器观察耗时。这次样例没有提速，不能推算真实项目重复率、干预率、准备成功率或整体收益。该导航会话按 CANCELED 收尾，临时令牌已撤销。上述依赖本机身份的脚本保留在忽略目录，不随源码分发。

## 回归命令和修复

- 在 metersphere-mcp 中执行 `npm.cmd run build`、`node --test --test-concurrency=1 test/*.test.mjs`，194 项通过。
- 在仓库根目录执行 `$env:MS_WHITEBOX_TEST_TIMEOUT_SECONDS='240'` 后运行 `python -u scripts/test_quality_whitebox_manifest.py -v`，11 项通过。原超时在本机并行构建时无法覆盖进程启动时间，保留默认值并允许测试环境设置时限。
- `python -u scripts/test-quality-migrations.py --integration` 通过 188–195 迁移校验和 5 项集成测试。延长 Windows 下等待临时实例释放文件的超时，保留进程退出校验。
- AgentMcpStreamableService 将单次交接领取的工具说明和执行分派统一，保留原有身份及事务内一次性领取校验。ZipUtils 区分无效目录和超量条目，仍在分配前拒绝。SystemParameterSecurityTests 仅在单元测试中隔离依赖 Spring 的翻译调用。三组 MySQL 测试从真实迁移中补建手工状态或业务预约表，保持原断言。
- 严格打包回归 137 项通过，命令如下。

```powershell
$env:MAVEN_OPTS='-Xmx900m -XX:ActiveProcessorCount=3'; .\mvnw.cmd -o -pl backend/app -am package "-Dmaven.compiler.useIncrementalCompilation=false" "-Dmaven.antrun.skip=true" "-DskipAntRunForJenkins=true" "-Dtest=CaseAssetServiceTests,CaseAssetSystemServiceTests,CaseAssetSystemPageTests,CaseAssetManagementMcpServiceTests,DataAssetMcpRoutingTests,DataAssetMcpToolsTests,PlanRequirementServiceTest,QualityEvidenceTests,QualityEvidenceWritebackTests,WhiteboxServiceTest,ZipUtilsTests,AgentMcpWriteRoutingTests,SystemParameterSecurityTests,DirectCaseIntentTest,AgentDirectExecutionTests,AgentMcpStreamableServiceTests,SharedConfigurationServiceTests,SharedConfigurationMcpToolsTests" "-Dsurefire.failIfNoSpecifiedTests=false"
```

前端入口、具体文件、构建与浏览器证据见 [前端全量回归追踪](full-frontend-20261216.md)。


|额外回归发现|入口|调用|后端|数据配置|验证|
|---|---|---|---|---|---|
|缺陷导出的服务端 ZIP 被普通上传限制误拒|MCP 缺陷导出与下载|现有 bug.export|AgentBugTransferService → AgentTempAttachmentService 内部存储，保留导出权限、大小、归属及下载校验|沿用临时附件及存储保护|导出成功、无导出权限、外部伪造用途、分块下载及本机联调|

## 后端全量结果

本机执行以下采集命令，允许 Maven 在失败后继续产出其他模块报告，另行核对 Surefire XML 并将任一失败或错误判为非零退出。应用包 SHA256 为 `A6A69EDA3BF53231E29B9D1AA1DBC436A84625A7C9E0669B4EB1FCDE2D53D8C9`。

```powershell
$env:MAVEN_OPTS='-Xmx740m -XX:ActiveProcessorCount=2';$env:JAVA_TOOL_OPTIONS='-XX:ActiveProcessorCount=2 -XX:MaxHeapSize=768m'; .\mvnw.cmd -o -fae -pl backend/app -am verify "-Dplan.review.repo.root=$pwd" "-Dmaven.compiler.useIncrementalCompilation=false" "-Dmaven.test.failure.ignore=true" "-DskipAntRunForJenkins=true" "-Dmaven.antrun.skip=true"
```

- 该轮 3,730 项中通过 2,122，跳过 326，断言失败 0，错误 1,282。agent-integration 模块 1,538 项中 1,273 通过、265 跳过、无失败和错误。AgentAttachmentDownloadTests 16 项通过，含外部普通上传不能声明 BUG_EXPORT，内部生成仍需当前导出权限。详见本机 `.build/all-final3.json`。后续独立运行的测试与主套件可能重叠，不能将两组数字相加或直接扣减跳过数。
- API、缺陷、用例、仪表盘、项目、系统、计划七个模块中，8 项直接出现 Docker 启动相关错误，其余 1,274 项的 Spring 上下文命中启动失败阈值，业务行为未经验证。本机缺少 Docker CLI、引擎管道及 Podman，WSL 查询返回 0x80080005。按用户要求不执行 Docker 镜像构建。当前仅完成直接启动 JAR 的就绪检查。具备可用引擎后，在本机隔离环境执行以下命令，保留真实失败。
```powershell
docker info
.\mvnw.cmd -o -fae -pl backend/app -am verify "-Dplan.review.repo.root=$pwd" "-Dmaven.compiler.useIncrementalCompilation=false" "-DskipAntRunForJenkins=true" "-Dmaven.antrun.skip=true"
```
- 运行 `python -u .build/flow-redis.py`。本机临时脚本单独启动 loopback MySQL 13336 和 Redis 16479，核对数据目录与 Redis 进程身份，退出时清理。选择 run.mysql 和 quality.redis 开关对应的测试，三个模块分别 3、5 和 107 项通过，合计 115。该脚本仅在当前工作树中可用。
- 新增评审回归测试的背景为原手工装配的重算服务缺少计划评审依赖。以真实 MySQL 验证旧计数路径时，显式让委托返回未接管。另用真实 PlanReviewApplicationService 验证归档记录的统计保持不变、任务进入 SUCCESS。两条路径不应混用，生产统计逻辑无修改。

- `python -u scripts/test-quality-migrations.py --all-mysql` 在 Windows 本机创建临时 MySQL 8 数据目录，拒绝占用中的 13326 端口，校验实例身份后运行 quality.mysql 开关覆盖的测试。系统 1 项、用例 47 项、Agent 176 项，共 223 通过、1 跳过。FunctionalCaseBodyRepairMySqlTests 的写入后故障恢复依赖 POSIX 文件系统，Windows 只跑到安全拒绝分支。该轮在默认套件之后多包含 1 项归档委托测试，未改动被测应用包。Linux 专用隔离 MySQL 就绪后，执行下列命令验证该条件分支，禁止使用已有业务库。
```sh
./mvnw -o -pl backend/services/agent-integration -am test -Dquality.mysql=true -Dsurefire.failIfNoSpecifiedTests=false -Dtest=FunctionalCaseBodyRepairMySqlTests
```


- `python -u .build/extra-storage.py` 启动本机临时 MySQL 13327 与 MinIO 的独立数据目录，首次因数据库目录名称不符合保护规则而被拒绝。使用测试要求的 msp14-isolated-mysql 目录重跑，缺陷图片并发与撤权 25 项、状态 1 项、MinIO 3 项全部通过，覆盖 30 MiB 原文件和十万行 CSV。临时脚本仅在当前工作树可用。未启用面向外部网络的图片测试，两个供旧浏览器脚本启动服务器的 fixture 默认关闭。
- `git diff --check` 检查跟踪文件。当前工作树包含本轮前累积的重构差异。以下为本轮主要文件，完整差异可用 `git status --short -uall` 查看。

|区域|文件|
|---|---|
|Java 执行与授权|DirectCaseIntent.java、AgentDirectExecutionService.java、AgentDirectExecutionTools.java、AgentMcpStreamableService.java|
|Node 客户端与说明|metersphere-mcp/README.md、executionPackages.ts、executionHints.ts、pageMemory.ts、prepareData.ts、preparationFeedback.ts、benchmark.ts|
|导出与压缩包|AgentBugTransferService.java、AgentTempAttachmentService.java、ZipUtils.java|
|Java 测试|DirectCaseIntentTest.java、AgentAttachmentDownloadTests.java、SystemParameterSecurityTests.java、QualitySchemaFixture.java、AgentLibrarySearchMySqlTests.java、DataAssetMigrationMySqlTests.java、GlobalDataExecutionMySqlTests.java、FunctionalReviewRecountMySqlTests.java|
|Node 验证与工具|stepReview.test.mjs、pageMemory.test.mjs、preparationFeedback.test.mjs、prepareData.test.mjs、benchmark.test.mjs、scripts/test-quality-migrations.py、scripts/test_quality_whitebox_manifest.py|
|前端与浏览器|详见 [前端变更及运行记录](full-frontend-20261216.md)|
|开发说明|本文、page-memory-20261216.md、preparation-feedback-20261216.md|

安装包回归经 remediation-navigation.spec.ts 调用 scripts/verify-installed-mcp.mjs，版本预期由仓库 metersphere-mcp/package.json 提供。仍需核对实际 stdio 握手、授权用例查询和原生附件读取，过期包不能通过。

|补充场景|入口|实现|持久化|验证|
|---|---|---|---|---|
|跨语言重放 XLSX|用例导出、原生 MCP 与 Node stdio|AgentCaseExportTools → FunctionalCaseFileService.validateFields → FunctionalCaseExportTaskService.start|旧 request_hash 和原 payload 保留，只允许服务端刷新字段标题，原文件和权限不变|不同标题复用，列 ID、用例、格式和顺序改变拒绝|

导出缺陷是本机真实应用回归发现的跨客户端差异。原生和 stdio 的 projectId、format、requestId、request 均一致，单独改变 Accept-Language 可复现。FunctionalCaseFileService 在导出前用服务端多语言列名覆盖所有表头，旧哈希把翻译差异视为业务变更。FunctionalCaseExportTaskService.java 保留旧哈希的直接匹配；发生冲突时仅对 XLSX 校验旧 payload 的完整性与格式，再比较去除三个表头数组内展示名称的请求树。不会更改原始快照，不放宽用例范围、列 ID、列顺序、导出格式或用户授权。顺序和并发插入冲突走相同校验。

`python -u .build/export-test.py` 通过隔离数据库和 Maven package 执行 54 项，全部通过。包含 FunctionalCaseExportMySqlTests.java 的 19 项、FunctionalReviewRecountMySqlTests 3 项、ZipUtilsTests 9 项、AgentAttachmentDownloadTests 16 项、AgentBugExportDownloadTests 4 项和 DirectCaseIntentTest 3 项。复测应用包 SHA256 为 `D30CA820F8E4F569629982C12A899073CC0A38EFA1044958C67B8118FF2364CD`。可用 `python scripts/test-quality-migrations.py --all-mysql` 复跑其中两组 MySQL 测试。

## 最终默认套件复跑

上文 3,730 项为跨语言修复前的诊断记录。使用相同后端命令重跑全部 21 个模块，`.build/all-final4.log` 与 `.build/all-final4.json` 对应最终 Java 代码。共 3,732 项，通过 2,122，跳过 328，断言失败 0，环境错误 1,282（8 次 Docker 初始化及 1,274 次 Spring 上下文失败）。默认跳过项新增的归档评审和跨语言导出两项均在 54 项真实 MySQL 等专项中单独通过。默认全量命令的结果仍为失败。没有推送、提交 PR、部署或开始正式验收。

## 新包浏览器复核

独立启动 D30CA820… 版本，就绪检查 UP。case-export-recovery.spec.ts 通过，原生与本机安装版 stdio 跨语言重放同一任务 ID，实际下载哈希一致，覆盖 Excel、XMind、断开 WebSocket 回查、停止与重试。质量策略测试改用本机独立 MySQL 执行同一批初始化 SQL，9 项通过，包括编辑和发布角色分离、撤权后 403 保留草稿及历史导入幂等。原 Docker 版未执行。前端生产构建包含 6,871 个模块，入口清单 6 项通过。

前端最终复验覆盖 529 项 Node 测试、9 个项目脚本、类型和生产构建。56 个浏览器场景包括 25 个夹具场景、22 个直连本地服务的场景和 9 个使用本机 MySQL 替换容器命令的策略场景。变更范围 ESLint 52 个文件、Stylelint 21 个文件零错误零警告。全仓 ESLint 249 个错误和 850 个警告、Stylelint 5 个错误均在变更集外，未调整旧代码或忽略规则。命令及明细见 [前端回归记录](full-frontend-20261216.md)。当前不满足全仓绿色交付条件。
