# 用例资产 MCP 操作矩阵（开发草稿）

依据真实前端cases.vue、catalog.vue、SystemCaseAssets、CaseAssetBatchActions、CaseAssetFileImport、asset-case-detail，以及CaseAssetController、CaseAssetSystemController和CaseAssetBatchController逐项追溯。新增统一工具metersphere.case_asset.manage；Node用caseAssets.ts直接调用原生工具，Streamable注册自身OperationExecutor协议。

|真实HTTP服务|原生action|权限及限制|
|---|---|---|
|catalog/page、catalog POST/PUT/DELETE、catalog/{id}/pin PUT/DELETE|catalog_list/create/update/delete/pin|CASE_ASSET READ及ADD/UPDATE/DELETE，组织目录归属|
|catalog/backfill、job/latest/retry|history_start/job/latest/retry|ADD写；历史扫描涉及的每个项目须Token白名单及当前FUNCTIONAL_CASE READ|
|case/page、options、GET case、referenced-projects|case_list/options/detail/references|READ；历史版本使用真实历史case ID；详情保持service内容协议|
|case POST/PUT/DELETE|case_create/update/delete|ADD/UPDATE/DELETE；DTO校验；写回源用例需Token白名单及源项目实时UPDATE|
|systems GET/POST/PUT/DELETE、modules CRUD、system-classification|systems、system_create/update/delete、module_create/update/delete、classify|READ及对应ADD/UPDATE/DELETE；复用系统/模块归属与依赖删除边界|
|sync-status、sync-failures、sync-reconcile、failure retry|sync_status/failures/reconcile/retry|READ或UPDATE|
|附件上传、删、下载|attachment_upload/delete/download|UPDATE写，READ下载；Base64最大30MiB，下载最大65536字节分块|
|case/import/excel、xmind、job、latest、errors/download|import_excel/xmind、file_import_job/latest/errors|IMPORT及READ；真实MultipartFile与现有解析/持久化作业|
|import/project、import/job/result|import_to_project/result|IMPORT及目标项目Token白名单、当前项目IMPORT或ADD、组织一致|
|case-asset-batches POST/GET/latest/advance/retry|batch_create/get/latest/advance/retry|按DELETE/CATEGORY/PRIORITY/TAGS动态匹配权限，原owner绑定；回写源项目须当前权限和白名单|
|catalog export-columns/export、export status/download|export_columns/start/status/download|READ+EXPORT；明确资产目录及选定用例；任务owner和原导出范围重查；文件不返回私密URL|

所有写action要求confirm=true、requestId，通过AgentOperationExecutor提交业务变更和原子回执；回放先重查当前角色、组织、目录/项目或作业归属。Token不增加Scope。调用CaseAssetService前验证当前登录actor匹配Token，并设置短暂线程组织上下文；finally恢复，不修改用户持久会话或组织选择。底层service保持其校验，不能以绕过Controller丢弃Shiro等价权限。

## 实际验证证据

- `javac -proc:none @.build/case-asset-javac.args` exit0：原生handler、管理service、单元与MySQL集成测试通过scratch编译。
- `java @.build/case-mcp-java.args` exit0：7个JUnit断言方法（只读无写回执、所有代表写入口明确确认、实时角色拒绝、事务内再授权、回放撤权拒绝、48action schema/非法字段校验）。
- `npm run build`（metersphere-mcp）exit0：Node工具和注册索引TypeScript编译通过。
- `python .build/case-asset-native.py --native-only` exit0，最终日志`.build/mysql-selftest/61d81bc0/native-suite.log`。全新隔离13326真实MySQL，3个组合测试：2个来源治理测试+1个Case MCP业务集成测试。实际CaseAssetSystemService和AgentOperationExecutor（非Mock数据落库）验证系统create/update、模块create/delete、分类/清分类、系统删除；同request结果重放；跨项目case拒绝；分类SQLSTATE45000故障注入时原分类与关联保留且无成功回执；撤权后旧回执拒绝。全程不写真实环境。
- SourcePolicy从MySQL的BINARY前缀表达式改为项目既有CAST(... AS BINARY(256))，修复H2兼容性；原LegacyServiceTests.familyMigrationRetainsEveryVersionCategoryAndManualCurrent所有assert保持，scratch运行exit0。

## 参数与回执

读写共有sourceProjectId、action。目录/用例/系统/模块正文放data（对应真实HTTP DTO）；对需要定位资源的动作传catalogId/id/systemId/fileId。写要求confirm=true和requestId；batch_create内data.requestId须与外层一致。case_update的data包含catalogId/id、expectedUpdateTime、sourceEditMode及选定源版本参数；服务原有乐观锁和写回/脱离来源边界保留。历史版本用其真实case ID读取，不创建虚假版本切换状态。

写回执canonical参数包含服务端解析organizationId，防止同一源项目跨组织移动后返回原组织回执。CaseAssetBatchService失败路径已改用AgentSafeDiagnostics与安全提示/traceId，不再记录原始Throwable或异常消息。

仍需根统一Maven全模块/相关服务测试、全量Streamable HTTP与浏览器链路验证。48action全部有真实service分发，但上述新增集成测试聚焦系统/分类/原子回执边界，不能将其称为47项全功能端到端通过。正式部署验收等待用户部署；不构建Docker镜像。

最终补充：Node `node --test test/case-assets.test.mjs` 4/4通过，覆盖原生调用转发/字段保留、读协议无需幂等键、分块边界、拒绝额外scope字段、后端拒绝不伪成功。Java第7项验证DELETE批量推进按存储动作授权，无多余UPDATE门槛；batch_latest同样重查动作权限。最终native还覆盖同请求换正文冲突，未产生第二份系统。


## 目录真实模板补充

HTTP `GET /case-asset/catalog/{catalogId}/template?type=Excel|Xmind` 返回二进制文件；网页不传任意projectId。CaseAssetTemplateService通过当前组织CASE_ASSET:READ和catalog→hub_module→active project组织关联选择真实schema。Token由sourceProjectId建立有效Token/白名单组织上下文，不能用该上下文业务项目代替真实hub schema。

MCP `case_asset.manage` 新增只读`template` action（catalogId/type）。HTTP生成流写入上限30MiB；原生工具单独限制64KiB文件，返回一次完整base64/fileName/contentType/total/sha256/complete。不能用offset分块重新生成ZIP，因为时间戳/ID可能变化。超过原生预算时明确报CASE_ASSET_TEMPLATE_LIMIT，提示页面下载，不返回complete或不完整base64。未增加缓存/DDL。检查实际Streamable.toolResponse及Node callNativeTool，两者保持完整结果，无裁剪；测试两路JSON总输出小于200KB。

复用FunctionalCaseFileService.writeExcelTemplate、FunctionalCaseXmindService.writeXmindTemplate及XmindExportUtil.writeTemplate，原项目下载入口也调用同一生成器。写入预算在OutputStream每次write前检查，超限立即拒绝，不是生成全部byte[]之后检查。

测试真实发现：中文重命名priority schema下旧Excel样例该列为空，新增红测实际失败；现从该schema合法选项生成显示值，真实preCheckExcel确认4条样例成功/0失败。XMind可选字段required=null原生成器空指针已改Boolean.TRUE.equals。XMind沿用现有填写说明模板，需替换节点字段说明与选项提示，不能冒称原始说明就是可直接导入的业务值。

`javac -proc:none @.build/case-template-javac.args` exit0；`java @.build/case-template-java.args` 3项测试exit0：H2真实目录/hub选择与跨组织拒绝；写入限额及HTTP/native分预算；真实Excel/XMind生成器（中文优先级/8中文字段）经真实handler及AgentMcpStreamableService.handle，再序列化整个JSON后验证文本content/structuredContent中base64一致、长度、SHA256、ZIP各entry CRC，验证HTTP文件也是合法ZIP，Excel真实preCheck4成功0失败。超预算故障通过真实Streamable返回CASE_ASSET_TEMPLATE_LIMIT且没有result/base64。

Node完整`npm test`目前61/61通过（包含新增4项Case SDK测试），tsc通过。模板新增测试和三处生成器修改待根下一轮Maven统一确认；浏览器按钮由根实现。未提交或操作真实环境。
