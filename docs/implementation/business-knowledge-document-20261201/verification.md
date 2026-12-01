# 业务知识正文 v3 验证报告 v1.2

基线：产品方案v1.0（2026-12-01）及冻结plan.md。分支codex/business-knowledge-document-20261201，基点7a36413f5fc728fd458cd899ec5f1d51bcef74cb。用户授权保留执行中心独立记录，仅从业务资产移除执行管理。本报告为开发验证，不代表已部署、真实SSO验收或独立审查批准；精确代码差异及最终审查报告绑定送审manifest/tree/patch和上游PR。

## 需求追踪与前后端对应
|需求|实现链路|证据|
|---|---|---|
|D1 正文章节/自定义标题|business-assets → BusinessKnowledgeEditor/API → knowledge validate/draft/publish → BusinessKnowledgeDocument → 不可变snapshot schema3|文档契约边界测试、真实Controller/JDBC发布和回读、前端挂载|
|D2 移除业务资产执行记录|移除reuse/basis页签和摘要/次数/选择；KnowledgeService取消records依赖；knowledge_get拒绝事实扩展|HTTP不查询records/快照无support；页面挂载|
|D3 独立记录保留|execution/reuse-records → execution/components/BusinessReuseRecords → reuse-record API/service|旧v2及新v3.operationKey固定引用测试；可选检查点不造实际结果|
|D4 关联流程|授权资产选项、可选固定版本 → 发布reader/归属校验 → 读时重查 → 有权链接/无权安全提示|撤销reader真实HTTP、目标正文不展开、新写越权拒绝|
|D5 历史兼容|browser旧版本直接可读；v1/v2新导入隔离草稿；新版编辑保留旧原文人工填写；旧迁移弹窗移出业务资产|历史hash/current保留、旧写不替换current、版本选择；无批量线上改写|
|D6 上传边界和接入|秘密拒绝；v3硬字段；原生MCP/Node/bundle1.7.0/模板/四技能同步|敏感无写入、运行字段拒绝、Node/native schema3、无新Scope/加密配置|

数据库复用现有business_asset/version/knowledge_draft/operation表，无新增DDL、密钥、Scope或配置。新知识标题独立于可选分类，旧版本及hash不自动改写；记录单向引用固定知识版本。

## 审查修复与交互完整性

- F01：独立记录操作下拉与单引用JSON一致；切换操作、来源项目清空冻结步骤，迟到响应不得回填，多引用手工JSON不被覆盖。
- F02：保留既有Agent来源授权。Agent v3发布先executor.connect，以真实sessionId/executorId提供source；服务按项目、executor、token、actor核验。Web人工发布不要求source；旧1/2仅隔离草稿可省略source，提供时仍校验结构。source不入知识快照。Node/native/bundle与契约、四技能同步，不把审查中取消来源建议误写成支持能力。
- F03：恢复草稿使用独立请求序号与组织/项目/窗口上下文隔离，最后一次明确选择生效；旧成功和失败不覆盖新正文、目标资产、草稿revision及CAS基线，切换目标使旧保存/校验失效。版本切换清空旧详情和比较选择，避免旧资产内容残留。
- 分类保留为可选scope元数据，不拼接标题；关联流程保留说明及可选固定版本，有权打开目标、撤权显示安全提示，正文不展开无权目标。

- D4事务修复：生产Boot3.5.7/Spring类代理拦截包级事务，测试代理显式AnnotationTransactionAttributeSource(false)。新增主体可读、关联追溯目标reader撤销HTTP测试：原实现catch嵌套requireReadable仍导致UnexpectedRollbackException，RED 1项失败；改为同组织及reader无异常SQL可见性预检后GREEN 1项通过，不返回不可读目标ID。日志`.build/document-d4-red.log`、`document-d4-green.log`，完整233项再次通过，来源授权未放宽。
- F04：独立记录证据图片使用evidenceSequence、recordId与generation隔离；切图、关闭预览或换记录使旧成功/失败失效，释放旧URL，防A慢B快响应覆盖。8项实际挂载回归纳入最终前端78项。
- F05：共享MCP契约已清除旧知识事实读取/列表摘要指引，事实分页仅通过独立reuse_record.list；仅本机技能文档变更。

## 实际验证命令与结果

命令从仓库根运行（另注目录除外）。

```powershell
mvn -o -Dmaven.repo.local=C:/Users/midoo/.m2/repository -Dfile.encoding=UTF-8 -DskipAntRunForJenkins=true -Dtest=Business*Tests,KnowledgeMigrationServiceTests,ExternalExecutorServiceTests,AgentMcp*Tests,AssetGovernanceMcpToolTests -pl backend/services/agent-integration test
mvn -o -Dmaven.repo.local=C:/Users/midoo/.m2/repository -Dfile.encoding=UTF-8 -DskipAntRunForJenkins=true -Dmaven.main.skip=true -DskipTests=true -pl backend/app -am package
```

后端最终233项，0失败、0错误、1条件MySQL跳过。716项Java测试期间输入前后SHA一致；随后仅3个Java文件规范EOF空白，测试输入与送审字节不混称一致；详见`.build/document-java-eof-normalization.json`（仅尾部空白证明）、`document-java-inputs.json`（测试输入）、`document-java-current-inputs.json`（规范化后输入）。未为EOF空白重跑测试；应用包与实际嵌套模块jar、10个变更main class逐字节一致。包SHA256为1d9ab88bada57a0a8db912ff8d8df1c269d2306a2728919c81034d3faaf9cdd0；证据`.build/document-backend-frozen.log`、`document-java-integrity.json`、`document-package-integrity.json`。skipTests打包不替代已实际执行测试。

Node（工作目录metersphere-mcp）：仓库Node20.8.1实际执行`node_modules/typescript/bin/tsc`后，对20个`test/*.test.mjs`逐文件执行`node --test <文件绝对路径>`，每次核对exitCode；68项通过。证据`.build/document-node-serial-summary.json`和`document-source-node-tests.log`。Node20 Windows直接npm test未展开通配符、`--test-concurrency=1`不受支持的失败均保留，最终采用串行调度而非改权限或隐藏失败。

前端（工作目录frontend）：

```powershell
node --test scripts/test-asset-*.mjs scripts/test-business-*.mjs scripts/test-knowledge-*.mjs tests/asset-*.test.mjs tests/business-knowledge*.test.mjs tests/execution-reuse-records-page.test.mjs
npm run type:check
npm run lint-staged
```

最终定向78项通过。最终F04类型检查`vue-tsc --noEmit --skipLibCheck --incremental`实际exit0，证据`.build/knowledge-v3-types.log`；前一F03的canonical `.build/document-f03-type-process.json` exit0仅为历史证据，不作为当前源码证明。scoped ESLint及Stylelint、预提交lint-staged通过，日志保留在`.build/document-*-types*.log`、`document-lint-staged-v12.log`及前端lint日志。

完整生产构建使用原插件与隔离输入：根目录`python .build/stage-knowledge-v3.py`；在`.build/usability-frontend-input`执行`../tools/node-v20.8.1-win-x64/node.exe ./node_modules/vite/bin/vite.js build --config ./config/vite.config.prod.ts --outDir ../knowledge-v3-dist`；根目录`node .build/verify-knowledge-v3-build.mjs`。最终F04构建实际exit0，6816模块、4m50s；1714项src/config输入与当前源码SHA全部一致，manifest入口资源存在，验证脚本exit0。证据`.build/knowledge-v3-build.log`、`knowledge-v3-stage-sha256.json`、`knowledge-v3-frontend-integrity.json`；revision为working-tree-business-knowledge-document-20261201-base7a36413，不将外部manifest标签冒充源码版本。最终index SHA256为b1788889ef6676461db6e7309e69f65d39bf28dcb4c30d344876e5d705ade98c。

## 真实UI与失败限制

本地18782→18783使用真实Controller/服务/事务/JDBC-H2，身份与外部源适配显式mock。已验证schema3上传→编辑独立标题/章节/操作/step/授权关联→发布→完整回填；变更摘要漏填安全拒绝并保留输入，补齐后新版本生成，旧hash/current边界保持。继续草稿可从全局入口恢复到原资产并保留CAS，不误建资产；发布后退出DRAFT列表但按ID保留。独立执行页保留v2/v3操作选择及可选检查点模板，未伪造实际结果或提交虚假运行。证据包括`.build/document-browser-final.json`、`document-draft-final-observation.json`、`document-d3-final-observation.json`、`document-f01-final-observation.json`；v1.2实际草稿/分类四字段/标题/关联说明/完整章节复核见`.build/document-v12-ui-observation.txt`。

真实失败保留：早期v3拒绝/旧v2直接发布、关联reader撤销触发嵌套事务回滚、旧表单断言及草稿/冻结步骤竞态均有对应修复回归；初次辅助方法编译错误修正后重编。截图在Ego、CDP及连接浏览器均Page.captureScreenshot超时，DOM/真实交互证据可用，未完成像素截图验收，不伪造图片。

## 未执行检查与风险

- Docker镜像构建：按用户要求不执行。
- MySQL条件套件：13326无监听，未新建基础设施。H2不证明生产MySQL完全兼容。既有专用服务可用后执行`mvn -Dquality.mysql=true -Dtest=BusinessKnowledgeMigrationMySqlTests -pl backend/services/agent-integration test`。
- 容器启动/健康、真实SSO/MCP/executor来源整链：用户合并部署并通知后执行，不擅自部署。测试容器检查`docker inspect metersphere --format 'status={{.State.Status}} health={{.State.Health.Status}}'`及`docker logs --since 10m metersphere`；正式容器名metersphere_prod。未完成该环境验收，不声称健康通过。
- 无容量压测；截图超时造成最终像素布局复核缺口。运行事实来源权限、真实身份和外部服务仍须部署后验证。

独立审查进行中，不预报批准。修复后审查仅对精确manifest/tree/patch成立；报告及最终结论随上游PR提供，Agent不自行合并上游。
### 本次仓库修改文件

- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/AgentMcpBundleService.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/BusinessAssetService.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/BusinessKnowledgeContract.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/BusinessKnowledgeDocument.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/BusinessKnowledgeService.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/BusinessReuseRecordService.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/ExternalExecutorService.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/service/KnowledgeMigrationService.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/tool/BuiltinAgentMcpToolConfig.java`
- `backend/services/agent-integration/src/main/java/io/metersphere/agent/tool/BusinessKnowledgeMcpTools.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/AgentMcpBundleServiceTests.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/BusinessAssetServiceTests.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/BusinessAssetTransactionProxy.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/BusinessKnowledgeBrowserFixture.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/BusinessKnowledgeDocumentTests.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/BusinessKnowledgeHttpIntegrationTests.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/BusinessKnowledgeMcpToolsTests.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/BusinessKnowledgeServiceTests.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/BusinessReuseRecordServiceTests.java`
- `backend/services/agent-integration/src/test/java/io/metersphere/agent/service/KnowledgeMigrationServiceTests.java`
- `docs/contracts/business-knowledge-execution-contract.md`
- `docs/contracts/business-knowledge-schema3-example.json`
- `docs/implementation/business-knowledge-document-20261201/plan.md`
- `docs/implementation/business-knowledge-document-20261201/verification.md`
- `docs/product_md/MSP-业务知识正文结构调整-方案-v1.0-20261201.md`
- `frontend/scripts/test-asset-governance.mjs`
- `frontend/scripts/test-asset-version-loading.mjs`
- `frontend/scripts/test-business-reuse-records.mjs`
- `frontend/scripts/test-knowledge-editor.mjs`
- `frontend/src/api/modules/business-assets.ts`
- `frontend/src/api/modules/business-knowledge.ts`
- `frontend/src/utils/assetImportTemplates.ts`
- `frontend/src/views/execution/components/BusinessReuseRecords.vue`
- `frontend/src/views/execution/reuse-records.vue`
- `frontend/src/views/test-asset/business-assets.vue`
- `frontend/src/views/test-asset/components/AssetImportGuide.vue`
- `frontend/src/views/test-asset/components/BusinessKnowledgeEditor.vue`
- `frontend/src/views/test-asset/components/BusinessVersions.vue`
- `frontend/tests/business-knowledge-editor.test.mjs`
- `frontend/tests/business-knowledge-import.test.mjs`
- `frontend/tests/business-knowledge-page.test.mjs`
- `frontend/tests/business-snapshot.test.mjs`
- `frontend/tests/execution-reuse-records-page.test.mjs`
- `metersphere-mcp/src/tools/businessAssets.ts`
- `metersphere-mcp/test/businessAssets.test.mjs`
- `metersphere-mcp/test/knowledge-tools.test.mjs`
