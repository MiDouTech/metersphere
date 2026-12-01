# 历史资产兼容及无密钥修复计划（2026-12-01）

用户本会话明确要求取消普通数据密钥校验，升级保证历史资产完整且正常；优先于此前默认隐藏所有旧正文的实施裁决。本轮不要求重新授权已批准修复/正常分支推送，提交前指定左殇独立审查。产品修复基线见docs/product_md/MSP-业务资产上传边界与历史兼容修复-方案-v1.0-20261201.md。代码基线60b6b39；功能分支codex/legacy-asset-compatibility-20261201。

|需求|前端入口/实现|后端接口/方法|数据/配置|验证|
|---|---|---|---|---|
|R1普通迁移无密钥|业务详情→迁移预览/确认/暂停恢复|KnowledgeMigrationService preview/commit/plan；原REST/native|新plan存普通JSON；保留旧密文读取兼容，不增加密钥；原版本不改|真实空encodedKey预览/提交/回读，原行hash不变，失败回滚|
|R2普通复用记录无密钥|复用记录保存/读取|BusinessReuseRecordService protect/saveLegacy/save|新补充字段普通JSON；业务资产不新增加密；敏感上传拒绝；既有密文只读兼容|空密钥真实服务外部记录与legacy迁移保存；已有密文兼容|
|R3历史资产完整发现|业务资产列表/树/搜索|BusinessKnowledgeService browserList/历史元数据；BusinessAssetController list|无DDL、无批量重写/删除|名称/分类/branchCount/搜索与旧服务一致；select/hash/status/pointer不变|
|R4历史详情正常|名称/查看/版本/操作分支/证据|browserDetail/browserVersions，Web旧格式显示；既有证据接口|原READ/reader授权；Web返回脱敏旧快照；Token默认知识仍隔离实例|真实HTTP旧格式详情/分支/证据引用；Web与Token边界；类型/lint/build/浏览器|
|R5规范同步|导入规范、MCP/技能契约|说明普通记录不需密钥；知识读取默认纯结构|兼容现有工具不新Scope|例子/实际参数与实现一致|

裁决：不把用户文档改成待整理占位，不自动迁移/覆写原文；授权的人工Web旧资产可原样管理读取，AI默认纯知识通道保持不自动注入历史实例。旧格式编辑仍保留既有隔离草稿语义并明确显示，不假称保存草稿已修改当前版本。本轮恢复旧详情/目录/搜索/版本/分支，避免强迫迁移才能查看。若核对发现持久化被改写，先找可逆恢复来源，不覆盖线上数据。

错误及边界：无密钥不作为新普通JSON写入失败；既有真实密文没有原钥无法解密，不伪造恢复。跨组织/reader撤销/Token白名单仍拒绝。前端异步上下文失效保持，失败保留输入及requestId。旧version/hash/状态/current指针逐项断言；回滚不删原数据。Docker镜像按用户约定不执行，其他验证命令/结果写verification.md；真实部署验收仅做已部署版只读核查，不自动发布新版本。
