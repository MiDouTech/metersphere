# 测试资产治理验证记录 v1.2（开发文档-草稿）

需求来源：用户2026-11-30七项反馈；基线55c9117d6e84de28b3fa4c4dcc93f01801ad555f。本记录区分本机开发证据和部署验收，不把实现、工具声明或模拟身份当作正式环境验收。

## 修复复审冻结结果（v1.2）

指定左殇完整初审报告为文档870ee868-8a76-4158-9ce5-843fa1054f01、v1.0/2026-11-30，SHA256 `5704b4ae3c7f3ed67aeebbe42d2e8aa9fe57259bb4dd932b8a09dcf76f965577`，结论需修改。G-01至G-05修复及逐项证据见review-resolution.md；不将作者修复视为已获复审批准。下面保留开发历史，最终交付证据以本节为准。

- 最终完整Maven V7：`.build/governance-backend-v7-test.log` BUILD SUCCESS，91类372项，0失败/错误、34数据库条件跳过。最终专用MySQL将这34项全部实际运行：`.build/mysql-selftest/c6d81040/native-suite.log` BUILD SUCCESS，18项case及16项agent，0失败/错误/跳过。包括新增真实版本发布/停用、幂等、授权与触发器故障回滚。
- `node --test scripts/test-data-assets-components.mjs scripts/test-data-assets.mjs`：71/71；`node scripts/test-asset-governance.mjs`：4/4；`node scripts/test-asset-batch-columns.mjs`：1/1（真实Arco、实际组件、列宽键盘与第二页）。实际HTTP拦截/导航测试通过。相关日志为`.build/governance-*-review-fixed.log`和`governance-batch-columns.log`。
- `npm.cmd test`（metersphere-mcp）：TypeScript编译及61/61通过，`.build/governance-node-mcp-v7.log`；参数化动作含新增publish_version/deprecate_version，网络端stub边界保留。
- 全frontend vue-tsc、test-asset相关eslint/stylelint再次全部退出0；最终生产V6构建6806模块、3m58s通过，源与临时目录1699输入逐一SHA一致。原插件完整保留，构建方法与先前Windows隔离输入规避相同。V5后仅清理新增测试脚本EOF空行，已重跑该测试并完整重建V6；766份运行时JS/CSS/index文件与浏览器实测的V5逐字节相同，详见frontend-runtime-integrity.json。
- 后端最终package BUILD SUCCESS（`.build/governance-package-v7-final.log`）；`verify-governance-artifacts.py`核对45个main文件的class/资源与内嵌模块一致，168和6份模板资源包含在包内；app SHA256 `a625f5a7df2c3e93efe7a8524e656651850afe257816de05f51a1041a1ab554f`。详见更新的artifact-integrity.json。
- 最终V5生产包的批量结果弹窗经浏览器实际鼠标220→280、键盘→290；使用CDP Page.reload并检查Window标记消失确认真实整页刷新，仍为290；第二页显示UI-CASE-11/12。案例输入为明确的合成只读API边界，验证真实前端组件/Arco，不声称执行了真实批量写入。图片batch-result-resize.png已查看。此前V4数据上传/字段映射/使用状态/来源恢复/版本局部403主链代码未改，结合新增真实Token预览和版本持久化测试复核。
- 本轮补充失败如实保留：新MySQL版本测试最初以分号拆脚本，误将V101注释中的分号后文本作为SQL；仅改测试为Spring ScriptUtils执行原迁移后，专项2/2及最终34/34通过；真实迁移和业务断言未变。Maven生命周期按同一工作区顺序执行；中途主动终止的打包尝试不计成功，采用上列最终完整打包结果。

## 需求与完整链路

|用户要求|实现与接口|本机证据|部署边界|
|---|---|---|---|
|执行记录污染|DataAssetSourcePolicy精确关联归档行/项目/arc-ID；Auto/Legacy排除；168迁移隔离纯系统源；列表/计数排除；来源治理GET与带revision/requestId的恢复POST|真实MySQL迁移、来源与幂等事务测试；浏览器保留同名前缀用户文件/合法execution-data，恢复后重新出现|未改部署库；混合源和人工版本保持原列表，不宣称已添加待核对标识|
|所有测试资产表格可调列宽|AssetTable复用Arco表格；AssetColumnHeader用于列表、嵌套表及原生内容/编辑表；本地偏好按用户/组织/表隔离|鼠标220→310、键盘→320、刷新320；四项新增SFC测试含隔离/边界；公共配置8个、系统用例表头可调；外层1920=视口1920|未改变全平台无关表格|
|更多按钮|业务资产边界清楚的a-button+下拉；数据保留更多操作按钮|真实浏览器展开合并/归档菜单|原操作授权保持|
|表头字段映射|上传preview实际解析不落库→明确NONE/FIRST_ROW→上传作业保存版本tabularSchema；records返回命名fields；schema-only PUT带expectedRevision；publication/lease冻结schema和命名records|下载TXT模板→3条无表头预览→2条有表头预览→上传READY→详情5字段2条；0103201/00300001保留；CSV复制后改字段名仍保留used；重复复制允许|旧无schema资产默认NONE，不擅自丢第一条；可在基本信息明确配置|
|版本无权限|BusinessVersions不再挂载即请求旧归属目录；显式按钮带真实项目；现有局部403选项；导航通配符仅用于壳预检|浏览器旧目录403显示本页错误和trace，hash保持versions；实际拦截器验证局部403/default403/401；导航预检不授予业务权限|真实SSO/角色投影待用户部署；并未移除数据的RBAC|
|五模块MCP完整性|business_asset.manage、test_asset.governance、case_asset.manage及原data/config/global工具；真实service、Streamable分发、Node适配、现有角色/白名单/确认/回执|完整矩阵见mcp-coverage.md、case-mcp-coverage.md；Node61测试含构建；Java工具/服务/传输与真实MySQL代表写链|未声称48个case action均经部署账号逐一运行；纯UI列宽/Tab切换无需MCP|
|规范模板案例|业务/数据/配置导入规范按钮与6例下载；用例按当前目录hub/custom schema生成Excel/XMind；原生import_guidance/template|六例实际Parser/TabularSchema或DTO校验与三份来源SHA一致；真实Excel预检4成功0失败；真实Streamable非ASCII ZIP完整性和超预算拒绝；浏览器下载TXT后完成导入|XMind字段说明与选项提示须改成实际用例内容；不是将说明节点直接用于生产|

## 实际执行

- `& .build/run-governance-backend.ps1`：V4 reactor BUILD SUCCESS，88个测试类共360项，0失败/错误、33项跳过。agent模块291项、15跳过包含需专用MySQL条件测试；其余跳过为原有外部环境条件，不能计作通过。真实MinIO3项无跳过。最初V1/V2修正H2 SQL兼容、测试路径及过时Scope断言；V3失败的3项为MinIO未启动；V4服务健康后通过。
- 错误分类后再执行Maven（`-o -Dtest=DataAssetExceptionHandlerTests,AgentExecutionExceptionHandlerTests,AgentSafeErrorMapperTests,AgentTestDataLeaseServiceTests -Dsurefire.failIfNoSpecifiedTests=false -pl backend/app -am test`，其余编码/repo/AntRun参数同上）：BUILD SUCCESS，25项全部通过。实际RecordController MockMvc隔离错误409；lease不可用稳定409/中文安全文案；原权限/错误边界保留。
- `node --test scripts/test-data-assets-components.mjs scripts/test-data-assets.mjs`（frontend）：71/71；包含真实上传Result封装转换、网络失败重试id、换分类/新选择id、切组织busy与旧请求失效。
- `node scripts/test-asset-governance.mjs`（frontend）：4/4，真实SFC；不把它当真实Arco指针测试。
- `node scripts/verify-version-inline-permission.mjs`（frontend）：实际HTTP错误转换与导航工具通过。
- `npm.cmd test`（metersphere-mcp）：61/61，包含TypeScript编译；Node HTTP测试网络端为协议stub，不等于后端真实服务全部运行。
- `& .build/governance-frontend-check.ps1`：eslint=0、stylelint=0、全frontend vue-tsc=0。一次并行类型检查因本机内存竞争主动终止，随后完整重跑通过，不计被终止运行。
- `& .build/run-usability-package-final.ps1`：BUILD SUCCESS；在编译与测试已执行后打包，命令跳过测试，不将package计作测试。
- `python .build/usability-native.py --native-only --native-test-filter DataAssetSourcePolicyMySqlTests,CaseAssetManagementMcpMySqlTests,DataAssetRecordMySqlTests,GlobalDataExecutionMySqlTests,DataAssetLegacyAutoMySqlTests,DataAssetLegacyConcurrencyMySqlTests`：新隔离MySQL，9/9、无跳过、BUILD SUCCESS；日志`.build/mysql-selftest/c31066e1/native-suite.log`。第一次尝试13327时，旧测试固定连接13326，被@@datadir安全断言拒绝，未运行写入；停止浏览器隔离库后按13326重跑，通过。不宣称首次运行通过。
- Node20执行`vite build --config ./config/vite.config.prod.ts --outDir ../governance-dist-v4`（`.build/usability-frontend-input`）：exit0，6806模块、3m60s；全部平台插件保持启用。沿用已记录的Windows生成文件读写限制规避：1698个输入逐项SHA一致的临时目录、同一node_modules，不禁用插件或改生产构建配置。既有第三方eval和chunk体积警告保留，未将警告写作新修复。
- `python .build/verify-governance-artifacts.py`：44个修改/新增main文件的class或资源与app内嵌模块完全一致；包含168迁移和6个模板资源；前端1698源输入/临时输入SHA全一致。app包SHA256=`e129c96eb0eb5200ff08b8e9c5e90eaa296c35e2f17343ef8ca25470b04a5f44`。详见artifact-integrity.json。
- `.gitattributes`仅对下载案例关闭文本换行转换并承认CRLF行尾；`python .build/check-governance-example-index.py`确认12份文档/资源的暂存Git字节与实际文件完全相同，避免换操作系统后模板SHA或内容变化。

## 浏览器与隔离边界

v1.1补充：另外9个条件测试类的24项原生MySQL测试全部通过、无跳过，日志`.build/mysql-selftest/fc6660b7/native-suite.log`，BUILD SUCCESS。合计V4的33个数据库条件跳过现均有本轮真实MySQL运行证据（核心9+补充24）。补充首次运行23通过、1错误：旧DataAssetMigrationMySqlTests只建160表，却调用当前分类查询而缺168隔离表；将该场景初始化接上真实168迁移及既有归档表后原断言保持不变，重跑24全部通过。该修订仅测试初始化，生产代码、模板与构建输入未改变。补充命令为`python .build/usability-native.py --native-only --native-test-filter CaseAssetCatalogIdentityMySqlTests,CaseAssetSystemMySqlTests,CaseAssetSourceBindingGuardMySqlTests,CaseAssetSourceMappingRepairMySqlTests,DataAssetMcpReplayMySqlTests,DataAssetMigrationMySqlTests,GlobalAssetMigrationMySqlTests,GlobalDataCategoryMySqlTests,SharedConfigurationAuditMySqlTests`。

Ego space17，脚本在`C:/Users/midoo/ego/test-assets-governance-20261130`。本机HTTP桥接真实Spring MVC/业务服务/事务/MySQL/MinIO；身份、组织和权限授予、平台壳及非数据接口为明确的合成边界。归档源按真实生产者arc规则种表，未宣称运行真实ArchiveService。403注入接口为合成失败，用于验证实际前端拦截器和页面。

发现并修复的运行问题包括：Arco文字裁切挡住鼠标分隔条（改为容器内命中）、uploadFile保留Result而API误读inner data（局部解包）、上传幂等生命周期与组织切换busy。初始脚本有导航等待/选择器错误，失败不计通过；重按真实DOM定向执行后取得以上结果。

HTTP桥接手工拆multipart时使用ISO-8859-1保留文件字节，初次上传中文文件名在该辅助桥接乱码；仅修正辅助桥接filename头的UTF-8解码后，用最终v4生产包重新预览并上传页面下载的案例，中文名称与5字段/2条记录均通过。未修改生产解析来迎合fixture。最终v4还重新验证了来源抽屉和versions局部403，图片为该包实际截图。

## 尚未执行及限制

- Docker镜像构建：按用户要求不执行。
- 新补丁正式容器启动/健康检查、真实SSO与完整部署端到端：须待用户合并上游PR并通知部署，未触发CNB/生产发布，不宣称已验收。部署后核对`/build-manifest.json`的commit与CI产物，再使用同一登录身份验证versions及上传核心路径。
- 真实低权限账号测试、历史同步两项目失败：按用户明确要求排除；单元/隔离库的撤权、白名单、跨组织和回放重授权检查仍保留。
- 没有新增外部告警平台；复用安全诊断和trace，不把测试日志当作已接入告警。
- 手动数据复制的已使用是共享资产状态；修改名称/schema不清理，旧无schema资产需用户明确选择表头。系统隔离恢复是显式操作，原文件、版本和引用均保留。

Modern Web Guidance：使用2026_11_10-47b4c80e的responsive-table指引，复用语义表格和带标签的键盘滚动区域；鼠标、键盘与内部滚动实际验证如上。
