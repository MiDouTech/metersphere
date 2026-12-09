---
name: msp-business-asset-management
description: Use when reading, extracting, classifying or uploading MSP reusable business knowledge, public configurations, test data references and separate execution reuse records across Web, WeChat and other test workflows.
---

# MSP 业务知识与复用记录管理

## 职责与调用

负责知识与运行事实分离、归类、读取及沉淀。实际页面操作由 visual-ui-testing 或 miduo-wechat-testing 承担，连接及 MCP 资源契约由 metersphere-agent 承担。本技能不重复规定浏览器、设备、缺陷判定或测试通过标准，也不扩大当前任务授权。

执行前读取、执行中分开记录、执行后归档和提炼。用户明确目标及用例优先；未指定且用户允许自主设置的参数可选择，不覆盖验收预期。流程以用户要求的业务终态为终点，中间产生业务ID不等于完成。

## 内容分流

| 对象 | 内容 |
| --- | --- |
| 业务理解 | 目的、业务说明、前提、参数定义、可复用step、预期终态、稳定规则及适用边界 |
| 公共配置 | 环境入口、定位策略、通用参数及秘密引用 |
| 测试数据 | 码包等可选择的数据及版本、使用状态 |
| 独立复用记录 | 本次输入、输出ID、逐步实际结果、异常、重试、终态、数据留存和证据关联 |
| 证据 | 原图、指差图、日志，由记录引用 |

业务理解不包含本轮数据章节、运行ID、活动ID、实际日期码段、通过失败结论或逐步日志。稳定规则中的数值（如主题字数上限）可以保留。知识不反向关联执行依据；具体观察事实按需读取独立记录。

## 先读后用

实际测试同时读取[目的驱动执行、执行包与恢复契约](references/execution-reuse.md)。业务知识、可移植执行包及本轮进度分别存储；MSP 是持久来源，本地仅缓存。新工具须先发现，缺失时使用已有事实/事件能力，不把本地改造当线上已部署。

1. 核对用户指定MSP站点；未指定默认.cn，明确要求.net则使用测试连接，不混用会话或资源。
2. 读取业务资产、公共配置并核对系统、环境、角色、租户及版本。组织级资源的sourceProjectId只是授权上下文，不把单项目空结果解释成全平台不存在。
3. 需要数据时读取测试资产-测试数据，核对内容、版本、使用条件；用户明确给定的范围优先。关键词无命中时检查分类或有界分页，不盲目跨项目高并发。
4. 固定知识/配置/数据版本引用，执行只取适用部分；历史实例值不是新任务默认值。账号秘密只在授权会话内取用，不日志输出或持久化。

## 业务理解契约

PC：平台→模块→页面:功能-测试内容；小程序：小程序名称→模块页面:功能。PC微信执行的小程序仍按小程序归类。技术scope字段映射业务分类，不能改变用户分类。

新正文使用schema3章节及operations/steps，完整字段见下方正文契约；step描述可复用操作，不填历史值，实际结果存独立记录。

同页面相关功能在已有资产中组织稳定分支，先查重再更新。提炼时逐条判断是否跨运行成立；一次成功不能证明所有组合。按规则标OBSERVED/INFERRED/UNCONFIRMED及来源类型，不把用户约定冒充实测。冲突保留原知识和新事实，记录适用范围，不静默覆盖。

## 记录及上传

执行中维护独立记录：运行及时间、环境/角色、知识版本/分支、配置和数据引用、实际输入、逐步预期与实际、业务输出、结论、异常重试、证据、数据留存与复用条件。默认保留业务数据，不自动清理。

上传接口和证据契约见 [MCP契约](references/mcp-contract.md)。先保存事实及证据，再提炼知识；记录保存成功不等于知识已验证，知识发布成功不等于任务已通过。

平台独立记录能力尚未证实可用时：发现当前MCP工具，检查既有执行记录是否可承载。无合适接口时保存独立本地记录及证据索引，报告待归档阻塞；仍可上传纯知识，不把事实塞回业务正文，不编造未来接口。

发布前核对业务正文无实例值、step可复用、最终结果是预期、稳定规则有依据；版本引用和证据归属正确。上传后回读全文、当前版本及关联，报告真实ID/版本和记录归档状态。无知识变化只新增执行记录，不机械升级知识版本。

## 分离示例

知识：至少设置一个奖项；填写本轮奖项名称、中奖数量及内容；保存后按本轮活动ID查询，核对预期状态。
独立记录：活动34665，中奖数量1、奖励1积分，列表回查已禁用。此处是边界示例，不作为默认测试输入。

## 交付边界

报告知识更新、记录归档、证据关联分别结果；缺失能力明确所需支持。测试交付规则由执行技能负责。本地schema3与独立记录实现不表示线上已经部署，具体协议与能力边界见MCP契约。

## 开发契约与能力发现

内容规则以本技能及 [MCP契约](references/mcp-contract.md) 为唯一维护源；执行技能仅引用。当前本地实现schema3、独立记录及人工迁移，未宣称线上部署或正式验收。目标环境工具发现和参数schema优先，缺失能力独立本地留存并披露阻塞，不把历史事实混回知识。

## 业务知识正文3.0（2026-12-01开发契约）

knowledge仅含title、process、businessScope、businessGoal、preconditions、operations、relatedProcesses、businessRules。固定章节为标题、流程、业务范围、业务目标、前置条件、操作分支、关联流程、业务规则；标题由用户维护，分类仅为可选scope元数据，不拼接标题。

operation={operationKey,title,description?,steps}；step={stepKey,title,content,expectedCheckpoint?}。operationKey/stepKey稳定；检查点可选，不强制参数定义、inputBindings或测试断言。操作用三级标题，step用四级标题。relatedProcesses={assetId,versionId?,description?}[]，读取目标仍校验当前权限及版本归属，不泄露不可读名称/正文。

title/操作标题/step标题1..255字符；process/businessScope/businessGoal及step.content为1..10000字符；description/expectedCheckpoint可选且最多10000字符。preconditions/businessRules为0..200项非空文本，operations/steps为1..200项，relatedProcesses为0..100项（assetId/versionId最多64字符、说明最多1000字符）。正文整体上限500000字符。

仅资产移除执行管理；执行中心独立复用记录及原工具保留。记录knowledgeRefs.branchKey引用v3.operationKey，固定版本及复合step身份继续适用。knowledge_get禁止includeExecutionFacts=true，不返回executionRecords；正文禁止supportRecordIds/supportSummaries/reuseRecordCount/recentVerification等运行耦合字段。

旧1.0/2.0上传保留原文为隔离草稿，不自动发布或改写；已发布旧资产正常读取和历史查看。转3.0须人工补齐正文，不从实际结果推断业务目标。稳定数字允许保存，秘密实际值拒绝上传；不新增Scope、加密、密钥或配置。Token仍关联当前用户权限、项目白名单和资源归属。本地契约不代表已部署或正式验收。

## Agent发布来源边界（F02，2026-12-01）

Web人工发布3.0不要求source。Agent MCP发布3.0必须先在同环境调用executor.connect，把返回的真实sessionId填写到source.taskId，并使用该连接的同一executorId；不能使用业务ID、用例ID或编造会话。source是Agent写入归属元数据，不是业务正文或执行记录，不保存到知识快照；不能据此把实际执行事实混入资产。通用Web schema3示例保持不含source；MCP调用按真实连接结果补充source。

旧1.0/2.0上传仅进入隔离草稿，source可选；提供source时仍须满足结构约束。这不等于Agent无source即可发布3.0，不取消既有来源授权，也不新增Scope、加密、密钥或配置。

后端依据：BusinessAssetService.validate（backend/services/agent-integration/src/main/java/io/metersphere/agent/service/BusinessAssetService.java，529行起）对非历史迁移的AgentTokenContext写入要求source，并查询external_executor_session校验id、project_id、executor_id、token_id、actor_id全部匹配；BusinessKnowledgeService.publishInternal将source传入submitDocument，并在构造知识快照时snapshot.remove("source")（233–237行）。行号可能随修改移动，以方法和查询条件为准。正式环境能力仍须发现和验证。

## 平台呈现与发布前复核

- 在「测试资产 → 业务资产」中，分类路径用于定位资产。业务范围另写适用对象、进入分支的条件及业务终点。例如指定码段分支适用于按单批次连续区间配置扫码奖励，流程结束于保存并回查。只填写导航路径的 businessScope 需重写。
- 业务目标说明业务角色希望达成的效果。操作说明交代该角色何时选择此分支、这样配置的用途；测试目的留在用例中。本次自主选择的策略只限定对应分支，例如“只保存不启用”的预期终态是活动可查且禁用。
- 每个分支应能从操作说明、step 和末步预期读出目的、做法及业务终态。step 指明参数来源、选择条件和核对方法，例如“填写所选批次允许区间内的起止流水号，并核对数量”。沿用既有字段，不增设正文顶层章节。
- 在「执行中心 → 独立复用记录」呈现本次实际输入、输出及证据。知识版本已发布且本次确有引用时，记录单向固定该版本。分别回读业务知识版本、独立记录和用例执行报告；仅回读到报告时，只确认报告发布成功。
- 用户要求查看上传效果时，按两处入口分别展示内容；使用同一份待上传正文生成预览。修改过的示例标明修订内容。未经页面核验标注“内容预览”，平台布局、空态文案及发布状态只按实际核验结果描述。


## 测试任务生命周期（2026-12-07）

接受实际测试工作时（包括专职测试 Agent 根据固定职责自主进入测试），在准备阶段读取并执行[运行闭环契约](references/execution-lifecycle.md)。纯咨询和用例设计不建立测试运行。事实记录不要求先有业务知识，知识仅在稳定变化时更新；分别回读运行终态、事实归档和知识版本。先发现目标环境能力，旧服务缺少新协议时明确记录待同步，不声称已部署。
