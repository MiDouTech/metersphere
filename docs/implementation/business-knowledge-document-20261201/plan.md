# 业务知识正文v3与执行管理解耦 Implementation Plan

> 执行使用 writing-plans 和 subagent-driven-development。用户已确认业务正文结构、保留执行中心独立记录，并授权开始执行；提交前指定左殇独立审查，批准后正常自有main/chenqifen合并推送及上游PR，用户合并部署。

**Goal:** 业务资产只管理规定章节的可复用业务知识；执行中心保留独立复用记录且支持新旧知识引用。
**Architecture:** 新写入schemaVersion=3.0，复用不可变business_asset_version/snapshot JSON和草稿/CAS/幂等，新增文档契约校验/渲染；读取保留v1/v2，原版本不批改。操作有稳定operationKey，记录仍用既有knowledgeRefs.branchKey引用操作，兼容v2。系统模块分类保留为可选scope元数据，不强制正文增加classification章节。
**Spec:** docs/product_md/MSP-业务知识正文结构调整-方案-v1.0-20261201.md。

## 冻结字段契约

knowledge = {title:string(1..255), process:string(1..10000), businessScope:string(1..10000), businessGoal:string(1..10000), preconditions:string[](0..200), operations:Operation[](1..200), relatedProcesses:Relation[](0..100), businessRules:string[](0..200)}。
Operation={operationKey:稳定key,title:string(1..255),description?:string(<=10000),steps:Step[](1..200)}。
Step={stepKey:稳定key,title:string(1..255),content:string(1..10000),expectedCheckpoint?:string(<=10000)}。检查点可选，不强迫业务文档填写测试断言；实际执行结果不允许出现在知识结构字段。
Relation={assetId:string(1..64),versionId?:string(1..64),description?:string(<=1000)}。授权校验由共用服务负责；指定版本必须归属于目标资产。列表/渲染不泄露不可读目标的名称/正文；用户显式点击目标仍走原权限。

Markdown固定顺序：# {title}；## 流程、业务范围、业务目标、前置条件、操作分支；每个operation为### {title}，每个step为#### step {序号} {title}；最后## 关联流程、业务规则。空可选章节仍保留标题。title不再由分类拼接。relatedProcesses展示资产链接和可选版本，不引入执行记录引用。

新Web/模板/MCP文档使用3.0。旧1.0/2.0导入/写入保留为隔离草稿，已发布v1/v2保持读取/历史查看，不自动覆盖、不要求迁移才能看。兼容导入原文保留，转v3编辑必须明确人工补齐文档级字段，不把旧实际结果推断为业务目标。迁移手工提交支持文档v3，旧迁移计划只读兼容，非法混存不发布。新3.0禁止supportRecordIds/supportSummaries/reuseRecordCount/recentVerification/includeExecutionFacts等运行耦合字段；不再从知识工具返回executionRecords，原独立记录工具保留。回滚保留既有数据，不加密、不引入配置或Scope。

## 需求链路与任务

|编号|需求/前端|后端/接口|数据配置|测试|
|---|---|---|---|---|
|D1章节和标题|BusinessKnowledgeEditor、详情、导入规范/模板、business-knowledge.ts|文档契约/validate/draft/publish/project/render，REST/native/Node3.0|snapshot schema3，原title独立；复用表，无新增配置|章节顺序/多操作step/空可选章节/字段错误/模板上传/UI读写|
|D2资产无执行管理|business-assets移除reuse/basis摘要及support选择|KnowledgeService取消recordSummary/support写读；knowledge_get不扩事实|原历史归档不删；新快照不写support/运行事实|知识链不调用records服务；页面无执行入口，原版本body/hash不变|
|D3独立记录保留|execution/reuse-records与BusinessReuseRecords支持operations|BusinessReuseRecordService引用/冻结step兼容2/3|知识→记录不反向耦合，记录固定知识版本|v2/v3操作选择、同名步骤复合ID、权限/证据/CAS不退化|
|D4关联流程|编辑选择ID/版本/说明、详情链接|发布共用reader/组织/版本归属校验|用正文引用，不混入项目级追溯关系；原追溯保留项目级|跨组织/reader撤销/错版本/归档目标/空关联|
|D5历史兼容|旧正文可看，编辑显示保留的原文|schema1/2读取兼容，旧写入隔离草稿，迁移v3|不改原版本、hash、current，显式发布才更新|旧资产元数据/内容/版本/独立记录仍可用|
|D6上传边界与规范|敏感错误安全提示，模板和四技能|拒绝实际秘密、原生Node/bundle契约同步|普通JSON不加密、无新Token Scope|秘密拒绝/稳定数字/幂等/未知结果状态查询|

- [x] 契约任务：先写失败测试，新增BusinessKnowledgeDocument及在Contract中路由3.0，提供branches(knowledge)统一操作读取辅助；独立契约实现及测试不改生命周期服务。
- [x] 编辑器任务：新3.0章节表单/模板/导入和草稿恢复，移除support记录选择；修改API类型，明确LegacyKnowledge与KnowledgeDocument。相关挂载/模板测试。
- [x] 页面/记录任务：业务资产移除执行耦合，保留版本/追溯；执行中心组件保留并支持v3操作/step及既有v2。实际页面/记录挂载测试。
- [x] 集成任务：生命周期3.0、新旧兼容、关联权限、默认出口；原生Node/迁移/记录服务和技能文档同步；真实HTTP/JDBC回归。
开发门禁与交付顺序：真实服务集成、前端类型/lint/完整生产构建、Node测试/build、后端package及class一致性；真实本地UI上传→编辑→发布→旧数据/记录回读；指定独立审查修复复审后提交和PR。Docker镜像按用户要求不执行，部署后健康/SSO验收等用户通知。

失败及边界：不自动删除历史记录或原字段；未知旧字段保留原文供人工查看，不默默丢弃；无权限关联目标显示安全错误；新写入运行字段明确拒绝；混存自然语言检测仅提示人工拆分，不承诺语义自动识别。异步context失效、错误保留输入/requestId、CAS与原错误协议保持。所有阶段证据写verification.md，不以局部测试当完整交付。

实施裁定：业务资产页移除旧“知识迁移对照”弹窗，因为该弹窗含执行事实编辑。历史正文直接可读；升级通过新版知识编辑器对照保留原文人工填写，不自动推断业务目标。原受控迁移接口保留兼容，知识发布使用v3，独立记录不反向挂入资产。
