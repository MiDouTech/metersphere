# MCP覆盖审计（开发文档-草稿，2026-11-30）

状态含义：implemented仅表示实现链存在；unverified表示本次尚无真实部署/身份验收；missing保留审计起始缺口，不能把schema声明视作调用证据。用例资产详见case-mcp-coverage.md。下方保留开发中的历史失败与当时待验证状态；冻结时的最终Maven、61项Node、原生MySQL及浏览器证据以verification.md为准。

## 起始审计结果与本轮处理

|页面/业务动作|浏览器HTTP|起始状态|本轮native/Node对应|实现与分发证据|运行状态|
|---|---|---|---|---|---|
|业务资产查询/归档列表|GET /business-assets?archived|search不支持完整归档筛选|business_asset.manage list|BusinessAssetManagementMcpService→BusinessAssetService.list|implemented / deployed unverified|
|业务资产详情/历史版本/原文下载/本地版本比较|GET /business-assets/{id}、/{id}/versions|get存在；独立versions缺|business_asset.get；business_asset.manage versions|已有get handler；新manage service.versions|implemented / deployed unverified|
|业务资产创建/上传/编辑|POST /business-assets|既有upload|business_asset.upload|既有BusinessAssetSubmission服务与Node adapter|implemented / deployed unverified|
|旧业务文档盘点/导入|GET legacy-unassigned、POST legacy/{id}/import|missing|business_asset.manage legacy_inventory/legacy_import|直接委托unassignedLegacy/importUnassignedLegacy；写confirm+receipt|implemented / deployed unverified|
|业务合并|POST /business-assets/{id}/merge|missing|business_asset.manage merge|验证BusinessAssetSubmission并检查context一致；service.merge|implemented / deployed unverified|
|业务当前版本切换|POST /business-assets/{id}/current-version|missing|business_asset.manage select_version|service.select，revision/reason|implemented / deployed unverified|
|业务归档/恢复|POST /business-assets/{id}/archive|missing|business_asset.manage archive(archived true/false)|service.archive，revision/reason|implemented / deployed unverified|
|业务证据预览|GET /external-executors/evidence/{id}|missing读入口|business_asset.manage evidence|ExternalExecutorService.evidence资源授权|implemented / deployed unverified|
|测试数据列表/详情/版本/内容/原文件|GET /test-data-assets及{id}/content/versions/file|既有|data_asset.manage list/detail/content/versions/download|DataAssetMcpTools真实switch→service，download bounded Base64|implemented / deployed unverified|
|测试数据新建/编辑schema/删除|POST/PUT/DELETE /test-data-assets|既有data对象|data_asset.manage create/update/delete，data.tabularSchema|service.save保留版本schema，delete revision；AgentDataAssetMcpWriteService原子回执|implemented / deployed unverified|
|数据上传/替换|POST uploads、PUT {id}/uploads|headerMode缺失|data_asset.manage upload/replace_upload(headerMode)|Node z.enum→native schema→parseJobs新重载；无表头默认NONE|implemented；Node透传测试通过|
|上传解析预览|POST uploads/preview|missing|data_asset.manage preview_upload|当前READ+UPDATE校验→parseJobs.preview；不写资产|implemented / deployed unverified|
|记录分页/复制/标记使用|GET {id}/records、POST records/copy/used|既有|data_asset.manage records/copy_records/mark_records_used|DataAssetRecordService返回命名fields/schema，稳定recordKey；used receipt|implemented / deployed unverified|
|批量修改/任务查看/重试|POST batches、GET jobs/{id}、POST jobs/{id}/retry|既有|data_asset.manage batch/job/retry_job|批次domain自持每行事务/回执；重试按actor归属|implemented / deployed unverified|
|数据旧文件盘点/导入|GET legacy/inventory、POST legacy/{id}/import|既有|data_asset.manage legacy_inventory/legacy_import|legacy domain source权限|implemented / deployed unverified|
|旧文件自动同步状态/运行|GET legacy/auto/status、POST legacy/auto/run|missing|data_asset.manage legacy_auto_status/legacy_auto_run|LegacyAutoService；write confirm/receipt/current source权限|implemented / deployed unverified|
|系统隔离项查看/恢复|GET legacy/system-items、POST .../{id}/restore|本轮新HTTP|data_asset.manage system_items/restore_system_item|SourceGovernanceService真实归属/源项目权限；恢复revision/requestId/confirm|implemented / deployed unverified|
|数据限制/数据分类|GET limits/categories|missing|data_asset.manage limits/categories|Token context校验；categories显式project重载|implemented / deployed unverified|
|数据发布给执行项目|POST {id}/publish|missing|data_asset.manage publish|DataAssetPublicationService；READ+项目VERSION:MANAGE；snapshot命名records/schema|implemented / deployed unverified|
|公共配置列表/详情/历史原文/下载|GET shared-configurations及versions、versions/{version}|既有|shared_configuration.list/versions/read|SharedConfigurationMcpTools→service，document参数保留原文/脱敏|implemented / deployed unverified|
|配置新建/编辑/批量导入|POST shared-configurations及/batch|既有|shared_configuration.save/batch|service.saveStructured与batch；版本并发控制|implemented / deployed unverified|
|配置切换当前版本/重新解析|POST current-version、retry-parse|既有|shared_configuration.select_version/retry_parse|同web domain事务/权限/版本；不经Generic缓存|implemented / deployed unverified|
|资产版本全局筛选/目录查询|GET test-assets/global/versions、catalog|missing|test_asset.governance global_versions/global_catalog|GlobalAssetCatalogService逐源项目授权、白名单/组织隔离|implemented / deployed unverified|
|分类树/创建/编辑/删除/排序|GET categories/tree、POST/PUT/DELETE categories|missing|test_asset.governance categories/category_create/update/delete/reorder|TestAssetGovernanceService受控Token上下文→原domain；confirm+receipt|implemented / deployed unverified|
|元数据/单项批量归类/来源治理|GET metadata、PUT category、POST category-assignments/batch/source-governance|missing|test_asset.governance metadata/assign/batch_assign/source_governance|复用DTO validation与domain资源读校验；Token project上下文拒绝不一致|implemented / deployed unverified|
|所有页面列宽/展开/搜索输入草稿/菜单样式|无业务写入|不适用|不适用|纯本地界面布局；实际查询筛选已列上述action|不要求MCP|
|规范模板/下载示例|静态本地模板六例|初始missing|test_asset.governance import_guidance|AssetImportGuidanceService返回与网页六例相同字节内容、SHA256及真实限制/表头规则；guidance parser测试校验|implemented / V2目标字节码+实际classpath定向强化断言PASS；全量Maven待根|

## 真实分发、授权、幂等

- Node adapters均调用MeterSphereClient.callNativeTool，使用/api/mcp Streamable tools/call，保留原参数；不是客户端模拟成功。
- business_asset.*与test_asset.governance在AgentMcpStreamableService明确走domain自持协议；新写由AgentOperationExecutor持久化变更与回执同一事务。data_asset.manage仍经AgentGenericMcpWriteService→AgentDataAssetMcpWriteService按action分类。配置保持原自持业务协议。
- 有效Token通过AgentScopeAssert/AgentBusinessAccess实时校验；requiredScope=USER_RBAC仅兼容字段，不新增功能Scope。GlobalAssetAccess校验当前用户、组织、项目白名单。业务服务继续检查资源与源项目；写确认、版本及domain规则保留。
- 新business/governance回执hash绑定_replayOrganization/_replayActor，禁止项目改组织后泄露旧回执。data原协议已有相同绑定。每次回放重新校验当前授权。
- TestAssetGovernanceService.withTokenContext仅从GlobalAssetAccess.context取得scope，ThreadLocal在finally恢复；不修改全局登录态或Shiro subject。

## 版本导航调查

当前route roles=['*']且usePermission.accessRouter直接放行。userLoginInfo只校验Token，不校验UI projection。因此未取得浏览器链路证据前，不能断言截图由该guard导致。

确认的另一处缺陷：SSO、普通/钉钉/企微登录redirect预检调用utils.routerNameHasPermission，旧实现既将'*'当具体permission，又检查旧managedRoutes可见快照；与accessRouter不一致。本轮仅导航角色检查hasNavigationRoles明确识别'*'（业务权限hasAnyPermission保持原有严格语义），route resource检查对显式通用容器保持同一语义。版本内容仍由组件READ权限和后端实际资源授权决定，无全局内容绕过。真实部署证据已由根取得：版本页首次可打开，随后GET /api/business-assets/legacy-unassigned HTTP403 RESOURCE_NOT_ACCESSIBLE，traceId=fcfe158b-4386-481a-ba33-5e9c27c79044；checkStatus对403默认导航no-resource使其他请求取消。BusinessVersions挂载时给项目限定历史接口传空projectId，并无条件预加载，是真实触发链。

修复：历史目录只在用户明确点击且有当前项目READ权限时拉取，传currentProjectId，切项目清理旧结果；版本页business/data/config/global目录读取显式使用已有handleForbiddenLocally，仅该请求的403拒绝给局部错误态，保持401/default403全局处理。未放宽服务端权限。

验证：node frontend/scripts/verify-version-inline-permission.mjs通过，直接执行真实HTTP responseInterceptorsCatch与AppError归一化，确认local403不导航且保留trace、default403和401仍交全局处理。真实部署修复后浏览器验收待根执行。

## 已执行与待执行

- npm.cmd test --prefix metersphere-mcp：初版headerMode增量后55/55通过，含tsc和新增tabularSchema真实adapter透传测试。完整管理动作增量后已重跑：60/60通过，含管理操作透传测试、新business/governance实际/api/mcp客户端HTTP传输测试和14个data动作HTTP透传；该结果验证Node适配，不替代真实后端运行验收。
- 新增BusinessAssetManagementMcpServiceTests：read准确委托、缺confirm不得触发domain或receipt；尚待根统一Maven执行。
- 待根统一Maven编译/相关native和MySQL测试；完整Node管理增量tsc+60测试已通过；待真实Streamable服务/角色撤销/白名单越界/资源跨组织/回执重放验收。未将这些写成通过。
- Docker镜像构建按用户要求不执行。无部署、无线上写入、无私密URL/Token采集。

- 相关8个前端修改文件eslint --fix复查退出0；type:check首轮仅AssetTable.ts:55/67的Vue h overload失败，根负责修复及重跑。

- 新AssetImportGuidanceService/Tests经scratch javac编译并直接运行真实测试方法通过；六例与网页导出字节哈希一致，CSV/JSON/TXT经实际DataAssetParser/TabularSchema，业务/配置经实际DTO Bean Validation。TEMP/asset-guidance-17c485e614424eeba422183c725473bb/run-fixed.args；最初全m2依赖混用触发Jackson旧版本NoSuchMethodError，显式使用项目Jackson2.19.2后通过，不将环境失败冒称业务缺陷。此前TXT结论撤回：该scratch测试仅验证NONE，不能证明TXT不支持FIRST_ROW；实际源码RecordService.project将TXT转CSV rows。新增FIRST_ROW五列/排除表头后2条/前导零断言，待Maven字节码重跑。

## TXT证据纠正（2026-11-30）

此前“TXT只能NONE、不支持FIRST_ROW”的推断错误，撤回。DataAssetParser TXT先返回原文，但DataAssetRecordService.project随后明确用CSV parser投影为rows；不能停在前一个节点判断功能终态。原scratch用NONE进行弱断言，虽运行通过，也不能支持该错误结论。

排查实际class来源：沿原run-fixed.args运行ClassOriginRunner，DataAssetRecordService/DataAssetTabularSchema/DataAssetParser均加载自本repo backend/services/agent-integration/target/classes，不是旧打包jar覆盖。RecordService.class SHA256=6b0966ec4006da624a053fac10eea9be9d162930545cd493950a68500de0725f；TabularSchema=12aa372433f51d2dc795dda64f6f1c1bfa71356866be17892ad2b4ff23352574；Parser=466e4111a60682a1c010b2898fc82836eece9a14716395fa84f8d875dc6846bf。实际TXT探针返回[[a,b],[003,004]]。

已将guidance与README同步为CSV/TXT逗号分列含表头案例使用FIRST_ROW，六例文件原字节保持不变。强化AssetImportGuidanceServiceTests：CSV/TXT均断言五列、第三列小标/第四列智能营销码流水号、headers={0}、排除表头后2条记录、0103201/09123273/00300001及00300002保留前导零。等待根Maven目标字节码后的正式重跑；原scratch“TXT不支持”的证据不可用于验收。

### 纠正后的定向运行结果

已等待V2 Maven产生目标字节码，随后独立javac新Guidance类及强化测试，并从V2 BusinessAssetMcpTests surefire XML提取实际java.class.path运行（scratch仅覆盖本轮新测试/Guidance类，RecordService/Parser/TabularSchema来自本repo Maven target/classes）。corrected-maven-cp-run.args定向执行退出0：CSV/TXT FIRST_ROW五列、headers={0}、2条数据、前导零全部PASS。此证据取代原NONE弱断言；正式全量Maven结果由根统一记录。

V2另捕获旧BusinessAssetMcpTests的Scope断言与2026-11-23授权约定冲突。没有只删除断言：替换为legacyScopesAreMetadataAndCurrentRolesRemainTheAuthorizationBoundary，使用真实H2表与GlobalAssetAccess/AgentBusinessAccess链，验证空scope有效Token按新授当前角色可写；无角色拒绝、撤权后AGENT_ALL不恢复权限、Token白名单越界拒绝、业务角色不获得配置权限、禁用Token即使有角色也拒绝。该定向测试使用同一Maven运行classpath退出0。

## 左殇完整审查G-03（报告870ee868-8a76-4158-9ce5-843fa1054f01）补充

原审计遗漏了versions.vue停用版本及catalog.vue通用发布（数据专用publish不等同通用发布）。现已补真实链：

|网页操作|HTTP|native/Node|权限/分发/回放|
|---|---|---|---|
|通用发布当前资产为不可变版本|POST /test-assets/catalog/{assetType}/{assetId}/publish|test_asset.governance publish_version，id/assetType/sourceProjectId，可选projectId目标项目|显式sourcePublishAsset→共享publishAuthorized→原snapshot/versionService；当前VERSION:MANAGE+资产类型READ；目标组织/项目白名单；confirm/requestId；OpExecutor原子回执与新写gate|
|停用版本|POST /test-assets/versions/{versionId}/deprecate|test_asset.governance deprecate_version，增加versionId|显式sourceDeprecateVersion→共享deprecateAuthorized→原versionService；回放前sourceDetail/sourceVersion精确校验type/id/project，权限/白名单/confirm/requestId/gate同上；冻结snapshot保留|

HTTP原方法仍用Shiro读取权限；新Token/source重载用真实GlobalAssetAccess/AgentBusinessAccess显式权限，未清Token或伪造Subject，未复制snapshot业务。新增TestAssetNativeVersionAuthorizationTests真实H2 RBAC→实际Catalog/Version服务链通过（底层mapper持久化为mock，未冒称native MySQL）；两个action的adapter成功/同key重放/支持参数变更冲突/越界项目/关闭新写仍可已成功回放/撤权拒绝参数化测试通过。javac与runner日志.build/write-gate-check/version-green.log。Node tsc+61测试通过；正式Maven及真实MySQL由根统一执行。

G-03持久化验收新增TestAssetGovernanceMcpMySqlTests（quality.mysql gated）：随机独立gov_version_ schema及严格清理校验，真实V44版本表/V21+V101回执迁移、真实MyBatis版本Mapper/VersionService/Catalog核心、同DataSource OpExecutor事务、真实Global/Business RBAC。仅原source目录查询及executable source边界mock；版本与回执持久化无mock。覆盖发布/停用/回放/换参/跨项目/撤权/新gate、SQL触发器失败原子回滚、冻结snapshot不变。独立javac通过，尚待根native runner自启数据库后执行；不报告为已通过。
