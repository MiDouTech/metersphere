# 业务知识与执行复用记录分离实施计划 v1.0（开发文档-草稿）

> 执行：按 writing-plans 和 subagent-driven-development 分工实施，既定指定独立审查前不提交。用户于本会话2026-11-30明确要求实施源方案及三项UI优化，作为本轮授权。

目标：稳定业务知识与真实运行事实分开保存、读取和授权，默认知识通道不返回历史实例；记录固定原版本；保留可审阅迁移和原事实。采用Spring/JDBC、既有不可变资产版本及事实根、Vue/Arco和既有MCP。

源方案：`C:/Users/midoo/Documents/automation_test/docs/msp-business-knowledge-separation-design.md`，2026-11-30版本。本文不把建议API或表名当现有能力；源码核查结论如下。

## 全局约束和实现裁决

- K01–K10、T01–T12及用户UI三项均保留；不清理业务数据，不自动删除合法数字，不将结构接收等同业务通过。
- 知识版本复用business_asset_version.snapshot_json，增schema/publication字段；schema2结构服务端校验并渲染Markdown。schema1写入隔离草稿，默认旧知识仅返回待迁移占位投影；原文仅受控历史/迁移读取。
- 默认search/get/versions/executor.context及导出、目录快照路径统一白名单投影；未发现现行业务知识向量索引，新增实现不得声称已重建不存在的索引。
- 记录优先引用TASK的executionId、SUBMISSION、EXTERNAL_SESSION，新增的是记录索引/关系及缺失事实补充，不复制已有TASK/SUBMISSION步骤或证据事实。LEGACY_UNATTRIBUTED保存迁移片段，run/session为空，不计实测次数。
- 现有external events只有短摘要，不能承载完整输入和steps；其独立补充事实加密保存于复用记录，仍绑定真实session，不创建第二个run。TASK/SUBMISSION实际事实动态读取原服务，禁止用户覆盖原结论。
- 迁移169用于知识版本/草稿/批次及幂等支持；170用于复用记录索引关系。原版本不改写，预览、人工拆分、CAS提交、批次暂停/恢复/逐项状态均需端到端入口。
- 组织级知识沿用BUSINESS_ASSET:READ/WRITE；事实按原sourceType的AI_EXECUTION或FUNCTIONAL_CASE权限；证据保持原归属；Token不新增Scope。读知识不等于读所有事实或秘密。
- 新请求使用统一sourceProjectId上下文、requestId、expectedRevision/baseVersion，Web与MCP共用服务；同键异体冲突，回放重新授权，写入开关沿用既有控制。
- 组织级全局语义及项目级关联追溯保留；Docker镜像构建按用户既有明确要求不执行，发布和正式验收待用户部署。

## 需求与真实代码映射

|需求|前端入口/实现|后端/接口责任|数据配置|测试|
|---|---|---|---|---|
|K01参数化知识|business-assets.vue知识编辑器、结构预览、校验定位、草稿/发布|BusinessKnowledgeContract、BusinessKnowledgeService；现有BusinessAssetController及MCP upload分流schema2|business_asset_version结构及publication元数据|T01/T02结构/键/绑定/实例提示/稳定数字|
|K02独立记录|资产详情复用记录、独立记录页及执行中心入口|BusinessReuseRecordService/controller，记录save/detail/list/evidence|真实run索引和加密补充、引用关系|T03/T04两轮、失败/阻塞及步骤完整性|
|K03默认隔离|默认业务理解预览和列表|公共投影串联旧search/get/versions/context和目录派生|旧版本保留，默认不回传实例|T05标记穿透所有默认通道|
|K04/K05证据及固定版本|记录详情证据、点击引用版本|复用源证据服务与资产版本归属校验|知识/配置/数据/证据引用及不可变版本|T06/T07归属拒绝、升级不改旧引用|
|K06迁移|迁移预览/对照、确认、批次状态/暂停恢复|KnowledgeMigrationService共用preview/commit/job|可恢复逐项批次、原文哈希、幂等|T08重复/中断/失败不丢原文|
|K07权限|页面及MCP工具可见和局部错误|GlobalAssetAccess+原事实源授权|菜单定义及既有角色适用，无Scope|T09只读/写/跨组织|
|K08并发|冲突、读取最新、保留输入与requestId|CAS/请求状态/组织actor操作幂等|唯一索引和审计|T10同体回放/异体/并发|
|K09数据|记录数据引用选择、条件/使用状态|DataAssetRecordService/版本元数据只读验证|固定dataset/version/recordKeys|T11旧版本/已使用条件明确|
|K10秘密|配置仅ID/version和用途|AgentFactCipher/SECRET引用拒绝正文回流|不持久化resolve值|T12快照/审计/错误无秘密|
|U01竖线居中|AssetColumnHeader/AssetTable真实Arco列边界|纯UI，无新API|用户/组织列宽偏好保留|鼠标/键盘、边界几何与刷新|
|U02固定操作列|测试资产所有操作表列固定右侧，参考用例资产|原有操作接口|无|窄视口横滚仍可操作|
|U03名称进入详情|business-assets.vue业务理解名称链接|与查看按钮同一get链|无|名称和查看同一资产/加载错误|

## 任务和接口边界

- [ ] T1 知识结构契约：独立BusinessKnowledgeContract校验、渲染、白名单projection；先失败测试。约定knowledge Map包含classification/branches，branch含purpose/businessExplanation/preconditions/parameters/steps/expectedOutcome/rules/applicability；warnings为path/code/message/suggestion，不自动清理数字。
- [ ] T2 记录索引与源适配：BusinessReuseRecordService.save(Map)/detail(context,id)/list(context,assetId,page,size)/evidence(context,id,evidenceId)/requestStatus(context,requestId)；复用真实事实，SECRET/证据/版本/CAS和幂等测试。新增文件由记录实施者独占，不改既有知识类。
- [ ] T3 知识生命周期和迁移：共用BusinessKnowledgeService与KnowledgeMigrationService，接既有REST/MCP/上下文及旧读取隔离，草稿不改当前指针，发布CAS；迁移人工确认及批次恢复。
- [ ] T4 前端：结构化知识、独立事实、依据版本、迁移对照、输入保留/错误/冲突；三项UI优化独立实现后集成。复用现有Arco、错误协议。
- [ ] T5 MCP与技能：原生和Node schema2、记录与迁移工具、能力发现/说明及四技能引用；实际参数示例与证据ID规则一致。
- [ ] T6 验证和审查：相关单元、真实数据库集成及迁移dry-run、前端类型/lint/构建、后端package、隔离端到端两轮BDE事实与默认投影；指定独立审查、修复复审后正常提交合并推送和上游PR。

## 审查重点

旧Markdown/标题/搜索片段绕过默认投影；草稿或失败发布误改当前指针；跨组织/跨Token证据与SECRET事实回流；复用记录动态源版本错配或覆盖原结论；迁移失败/重试重复创建或遗失原文；长表头与固定列拖拽命中冲突。

具体运行命令、结果、未执行条件和遗留风险在verification.md逐次记录，不以编译作为功能验收。
