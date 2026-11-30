# 指定独立审查修复对照 v1.0（开发文档-草稿）

审查依据：指定左殇0538c5c8-3cb8-4047-a0c6-73d2b1d63eb0，完整审查报告870ee868-8a76-4158-9ce5-843fa1054f01，v1.0/2026-11-30，SHA256 `5704b4ae3c7f3ed67aeebbe42d2e8aa9fe57259bb4dd932b8a09dcf76f965577`。旧完整差异`d6b2963750c7ed40820df5227295465a513a4e1330636c050d3387328be0b94f`结论需修改，不作为本轮批准。下表是作者修复与运行证据，待对新完整差异复审。

|发现|具体修复|实际验证|
|---|---|---|
|G-01/P1 新管理MCP绕过写开关|BusinessAssetManagementMcpService、CaseAssetManagementMcpService、TestAssetGovernanceMcpService读取原有`agent.mcp.business-writes-enabled`；仅在OpExecutor的新写supplier检查，读和成功回执回放保留；回放仍先按当前权限授权|三服务新单元断言；CaseAssetManagementMcpMySqlTests真实成功回执、false下原key回放、新key不写业务/回执、撤权拒绝；通用版本新action同样受门禁。V7完整Maven与最终34项MySQL通过|
|G-02/P2 Token预览空项目|DataAssetParseJobService.preview增加显式sourceProjectId重载；HTTP原三参数委托null继续Session语义；DataAssetMcpTools.preview_upload传入project；没有清Token、信任客户端组织或删除内层授权|DataAssetMcpToolsTests实际TokenContext、真实GlobalAssetAccess/ParseJob/parser/native分发，FIRST_ROW/NONE、白名单/组织/撤权与无SQL写入；SQL/activeToken是明确的可控fixture。新增用例已在V7正式执行|
|G-03/P2 版本停用及通用发布遗漏|test_asset.governance增加publish_version/deprecate_version，native/Node/schema/文档同步；Catalog新增sourcePublishAsset/sourceDeprecateVersion，复用authorizeSource+目标项目VERSION:MANAGE及共享原业务核心。网页原Shiro流程不变；原生不伪造subject、不清Token|新增H2权限/domain单元链与真实MySQL TestAssetGovernanceMcpMySqlTests；真实MyBatis版本持久化、OpExecutor回执同事务、publish/deprecate同key/换参冲突、白名单、gate、SQL trigger故障回滚、撤权拒绝；版本快照字节保持。源catalog行/源snapshot读取边界明确mock；版本及回执写入和权限SQL真实。Node61测试含新动作透传|
|G-04/P2 批量结果表未转换属性列|CaseAssetBatchActions结果表采用3个明确a-table-column插槽，保留caseId/state/message与每页10条；复用AssetTable，不扩展未使用的属性列能力|真实组件+真实Arco回归：修复前0手柄红测，修复后3手柄、键盘与第二页1/1通过；V5生产包浏览器实际鼠标220→280、键盘290、真实整页刷新后290、第二页11/12；case批量数据为只读合成API，未冒称批量写入端到端|
|G-05/P2 schema校验误归500|DataAssetErrors白名单穷举10种schema稳定校验消息→DATA_ASSET_VALIDATION_ERROR/400；未知异常仍脱敏500|DataAssetExceptionHandlerTests实际Parser/ParseJob预览重复头/不齐行、schema PUT边界及native全部10消息/未知500；红测2失败复现，修复11/11；V6及V7正式Maven通过|

## 反向覆盖核对

- `catalog.vue`“发布资产版本”→ `publishTestAssetCatalog` → POST `/test-assets/catalog/{assetType}/{assetId}/publish` → 原Catalog发布核心 → native `test_asset.governance publish_version` → Node governance adapter。
- `versions.vue`“停用”→ `deprecateTestAssetVersion` → POST `/test-assets/versions/{versionId}/deprecate` → 原VersionService停用核心 → native `test_asset.governance deprecate_version` → Node governance adapter。
- 原生两个新action均保留目标项目MANAGE、类型READ、组织/Token白名单、明确confirm、稳定requestId、原子回执、回放重授权。没有新增Token Scope。
- 历史版本不可编辑的产品规则保留；停用不修改内容快照，既有冻结引用的快照数据不随当前资产改变。
- 其余五模块动作矩阵见mcp-coverage.md、case-mcp-coverage.md；纯界面列宽/Tab不增MCP操作。此次不再以工具枚举自身作为网页动作分母。

## 最终运行层级

完整Maven V7：372项、34数据库条件跳过、0失败；专用隔离MySQL把全部34项实际执行且0跳过/失败，日志`.build/mysql-selftest/c6d81040/native-suite.log`。新增两个管理服务MySQL专项也在`.build/mysql-selftest/f895fbca/native-suite.log`2/2通过。MinIO3项在V7实际执行；前端71+4+1、实际权限转换脚本、全类型/lint/style、V5生产构建、Node61均通过；最终package与45main/1699输入一致性通过。具体命令、历史失败和真实部署边界见verification.md v1.2。

测试初始化问题未藏为业务修复：新版本MySQL测试首次误用分号拆V101注释，改测试用Spring ScriptUtils执行原DDL后通过，未改迁移和断言。MCP写开关最初红测为旧target不存在配置字段，不宣称旧false配置下已独立执行数据库写入；关闭/回放的真实数据库结论来自上述最终MySQL测试。

## 非阻断建议与边界

G-06/P3：来源治理抽屉当前按组织加载隔离项再授权过滤、内存分页，存在全量加载和N+1容量风险。尚未做大规模性能实测，作为明确的非阻断维护建议保留，不把推测当作生产故障，也不声称已优化。当前授权后total与可见性语义保留。

正式容器健康/SSO/新补丁部署验收仍待用户部署；Docker镜像按用户要求不验证。报告本身和作者修复记录不构成复审通过。只有新完整patch获得指定左殇结论后进入既定提交/自有分支合并/上游PR流程。
