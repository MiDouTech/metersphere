# 自查记录（开发草稿）

|需求|入口|前端或客户端|后端|数据和配置|验证|
|---|---|---|---|---|---|
|防止空选择扩展为默认用例|ChatGPT|testContext.ts 已限制最少一项|TestContextTool → TestContextService|无|空列表拒绝且不查询|
|异常响应停止后续读取|ChatGPT|testContext.ts|同上，保留项目解析和权限|无|损坏文本、空详情、非法行不继续查询|
|容器静态检查|构建文件|frontend/Dockerfile|Dockerfile、Compose、启动脚本|不启动容器|解析与本地文件核对|

## 自行静态审查与验证

本次复核聚焦改动中的计划读取、前置准备、回写、容器输入。没有逐行审查分支全部文件。按用户新要求仅做容器静态检查，不进入指定会话。

- 已修复。原生 TestContextService 收到显式空 focus 后会返回默认用例。现在查询前拒绝空列表，省略 focus 仍按默认数量读取。TestContextServiceTests 新增零交互断言，Surefire XML 已确认执行。
- 已修复。testContext.ts 原先直接解析返回文本。注入损坏文本时复现 SyntaxError 并带出原文。现在解析失败或行结构不合法时返回 INVALID_CONTEXT_RESPONSE，不继续知识和历史查询。testContext.test.mjs 复测四种异常。校验覆盖结构和计划标识，项目别名仍由后端解析。
- prepareData.ts 复核已批准批次、库存回查及不确定写入，测试覆盖丢包、部分成功、重定向不自动重发。testResults.ts 检查重复用例或请求、逐条结果和 UNKNOWN 分流。没有对真实第三方执行批量写入。
- 8 个 Dockerfile 检查 COPY 路径和多阶段引用、JSON 形式启动命令，2 个 Compose 文件检查 YAML 和服务依赖，Git Bash sh -n 检查 deploy/run-with-wecom-bridge.sh 和 deploy/cds/entrypoint.sh，前端 5100 端口一致。根 Dockerfile 依赖预解包 JAR 和 Maven 资源复制，本机原始源码目录不具备全部生成文件。按现有 JAR 目录结构、工作流和 backend/app/pom.xml 对照，跳过资源复制时不可直接用根 Dockerfile。未验证镜像拉取、构建、启动、运行健康和容器集成。
- 本次未改前端、数据库、授权策略。既有 58 项浏览器结果使用修复前制品。本轮未复跑原全仓容器套件、浏览器、隔离迁移或部署验收，不能由本次白盒结果推导全部功能正常。

## 本机执行命令

仓库根目录运行以下命令。Java 模块 1544 项，1279 通过，265 跳过，0 失败，0 错误。白盒报告校验 11 通过。MCP 编译通过，217 通过，无跳过。容器核查脚本为本机临时工具。

~~~powershell
$env:MAVEN_OPTS='-Xmx720m -XX:ActiveProcessorCount=2'
$env:JAVA_TOOL_OPTIONS='-XX:ActiveProcessorCount=2 -XX:MaxHeapSize=720m'
.\mvnw.cmd -o -pl backend/services/agent-integration -am test "-Dplan.review.repo.root=$pwd" "-Dmaven.compiler.useIncrementalCompilation=false" "-DskipAntRunForJenkins=true" "-Dmaven.antrun.skip=true" "-Dtest=io.metersphere.agent.**.*Test*" "-Dsurefire.failIfNoSpecifiedTests=false"
$env:MS_WHITEBOX_TEST_TIMEOUT_SECONDS='240'
python -u scripts/test_quality_whitebox_manifest.py -v
python .build/selfcheck/container.py
Set-Location metersphere-mcp
npm.cmd run build
node --test --test-concurrency=1 test/*.test.mjs
~~~

先前全仓回归命令和隔离环境说明见 [联调记录](context-20261217.md) 与 [浏览器记录](release-ui-20261218.md)。本轮无提交、推送、PR 或部署。
