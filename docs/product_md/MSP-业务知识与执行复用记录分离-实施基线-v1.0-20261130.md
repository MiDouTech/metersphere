# MSP 业务理解与执行复用记录分离实现方案

日期：2026-11-30。状态：设计交付，未实施平台代码。接口及表名除明确列为已观察外均为建议命名，落地前须映射实际仓库，不视为现有能力。

## 1. 问题与目标

现有Markdown可混入本轮活动ID、日期、码范围、实际结论和工具日志，AI默认读全文后将历史实例当成下一轮输入。仅在同文档加“本轮数据”章节不构成分离。目标是：稳定知识可复用，实际事实独立留痕，默认读取不混入历史实例，证据链可追溯。

不删除稳定规则中的合法数字；不自动宣称单次观察证明所有组合；不改变用例预期优先级；不把平台接受结构当作业务验证。

## 2. 当前事实与待核实项

已观察MCP：business_asset.search/get/upload、shared_configuration.list/read/resolve、data_asset.manage、executor.connect/evidence；业务资产包含不可变版本及当前指针，支持来源和证据关联。测试站组织级资产使用sourceProjectId作组织授权上下文。证据ID只能由executor.evidence取得，URL不是证据ID。

独立复用记录与既有执行记录如何复用、数据库表/路由、角色权限键、索引及存储布局未审计。实施第一步搜索现有入口、路由、API、服务及迁移，形成真实文件映射，不直接新建第二套执行事实表。

## 3. 职责与技能调整清单

| 技能 | 保留 | 补充/修改 | 剔除或迁移 |
| --- | --- | --- | --- |
| visual-ui-testing | Web执行、需求追踪、断言、视觉范围、缺陷及报告 | 调用共享技能；显式环境优先；输出事实交给记录 | 分类/知识模板/上传协议的重复正文迁移；去掉同文档本轮数据 |
| miduo-wechat-testing | PC微信优先pywinauto、手机回退、环境和扫码 | 调用共享技能；按实际终点执行，结果与知识分开 | 相同资产规则与混存样本迁移，不把历史坐标或账号变通用规则 |
| metersphere-agent | 连接、环境、MCP契约与权限 | 复用已有连接；归属、幂等及读后核对；组织上下文 | 不决定知识语义、测试通过标准及操作工具 |
| msp-business-asset-management | 新的共享职责 | 知识/配置/数据/事实分流、分类、模板、提炼与归档 | 不重复Web、手机操作及缺陷判定 |

主规则唯一维护，旧引用文件仅作跳转，避免复制导致分叉。本轮已按上述方向调整文件；既有执行技能其他测试规则不转移到知识技能。

## 4. 需求追踪

| ID | 需求 | 前端入口 | 服务/API责任 | 数据 | 验收 |
| --- | --- | --- | --- | --- | --- |
| K01 | 参数化知识 | 测试资产-业务资产编辑 | 知识validate/publish | 结构化版本 | T01/T02 |
| K02 | 独立记录 | 资产详情-复用记录、执行中心 | 记录upsert/detail | 既有run优先 | T03/T04 |
| K03 | 默认隔离 | 业务理解预览 | knowledge默认projection | 不返回实例 | T05 |
| K04 | 证据归属 | 记录证据区 | 附件及归属检查 | 记录-证据关系 | T06 |
| K05 | 固定版本 | 记录关联区 | 快照引用校验 | 多对多版本关系 | T07 |
| K06 | 历史迁移 | 管理-迁移预览 | preview/commit/job | 幂等迁移批次 | T08 |
| K07 | 权限一致 | 页面/API/MCP | 统一组织授权服务 | 审计 | T09 |
| K08 | 并发与重试 | 冲突/提交状态 | revision+幂等 | 唯一索引 | T10 |
| K09 | 数据引用 | 测试数据及记录页 | 状态和版本检查 | 数据使用引用 | T11 |
| K10 | 秘密保护 | 配置引用展示 | SECRET解析独立 | 不存秘密值 | T12 |

## 5. 内容契约

### 5.1 业务理解

分类：PC为平台→模块→页面:功能-测试内容；小程序为名称→模块页面:功能；技术scope与业务展示分开映射。PC端执行小程序不改变分类。

每个分支字段：branchKey、purpose、businessExplanation、preconditions、parameters、steps、expectedOutcome、rules、applicability。规则可带verificationStatus和依据关系；详细事实不回填正文。

parameters包含key/type/required/sourcePolicy/constraints；sourcePolicy可为USER、CASE、CONFIG、DATASET或AUTHORIZED_CHOICE。不得自动用上次记录值填default。合理稳定默认必须有业务依据，单次自主选择不能升级默认。

steps包含stepKey、actionTemplate、inputBindings、expectedCheckpoint；expectedOutcome描述终态及回查方法，不含本轮pass/fail或活动ID。稳定规则数值如maxLength=20允许。实际日期、码段、活动ID、奖项值不进入知识正文。

### 5.2 独立记录

包含recordId、organizationId、sourceProjectId、runId、executorSessionId、status、revision、开始结束时间；环境/角色/客户端版本；knowledgeRefs(assetId/versionId/branchKey)；configRefs(id/version，不含秘密值)；datasetRefs(id/versionId/recordKeys)；actualInputs、steps、businessOutputs、actualOutcome、errors、attempts、retention及evidenceRefs。

每步事实包含stepKey、attempt、startedAt/endedAt、实际输入输出、expectedSnapshot、result和证据关联。只有本轮终态结论PASS/FAIL/BLOCKED；进行中RUNNING。冻结用例清单，结束时无无故遗漏项；BLOCKED必须具体原因、尝试证据、所需支持和恢复步骤。不能用状态变换伪造执行覆盖率。

记录固定引用执行时版本，知识升级不能改旧引用。修订走revision及审计；删除/归档遵循原数据保留策略，不自动清理业务数据。

### 5.3 BDE分离案例

知识：至少设置一个奖项；填写本轮流水号范围，核对区间数量；完成策略保存后按活动ID回查。
记录：活动34665，01054623—01054652，30码，1个中奖码/1积分，已禁用。实例只存在记录/测试数据，AI默认知识接口不返回这些值。

## 6. 数据模型（建议）

优先扩展现有资产版本和执行事实模型；只有现有模型不能承载时才新增以下逻辑表。

- knowledge_version：id、asset_id、schema_version、structured_content、rendered_markdown、content_hash、base_version、created_by/at。Markdown由结构化知识渲染，不含运行事实。
- reuse_record：id、org_id、source_project_id、run_id、session_id、status、revision、environment_snapshot、actual_inputs、business_outputs、actual_outcome、retention、created_by/at、updated_at。
- reuse_record_step：id、record_id、step_key、attempt、expected_snapshot、actual_input/output、result、error_category、时间。
- record_knowledge_ref：record_id、version_id、branch_key；一条记录可涉及多资产。
- record_config_ref / record_data_ref：固定版本和记录键，秘密只保存引用。
- record_evidence_ref：record_id、step_id、evidence_id、role（原图/标注/日志），校验归属和存在性。
- knowledge_support：version_id、rule_or_branch_key、record_id、step_key、support_type；知识仅提供关联摘要。
- migration_batch/item：源版本、目标知识版本、目标记录ID、映射、状态、失败原因、revision及哈希。

索引：org+asset+current、org+record+time、run/session、record+step+attempt；幂等键按org+actor+operation唯一。外键或同等事务校验保证关系存在；组织隔离不靠前端传参。正文容量与分页沿用实际服务限制，禁止无限展开。

## 7. API与MCP设计（拟议）

先为现有run/结果接口增加需要的引用，不能只因下述命名就另建重复接口。REST和MCP共用业务服务及授权，不能只在MCP提示词校验。

| 操作 | 建议REST | 建议MCP | 返回边界 |
| --- | --- | --- | --- |
| 读知识 | GET /business-assets/{id}/knowledge | business_asset.knowledge_get | 默认仅知识+依据摘要 |
| 校验 | POST /business-assets/validate | business_asset.validate | 结构错误与混存警告 |
| 发布 | POST /business-assets/{id}/versions | 兼容现有upload | 纯知识，版本/哈希 |
| 保存记录 | POST /reuse-records | reuse_record.save | recordId/revision/status |
| 读记录 | GET /reuse-records/{id} | reuse_record.get | 本次事实；敏感字段权限控制 |
| 列记录 | GET /business-assets/{id}/reuse-records | reuse_record.list | 摘要分页，不展开输入 |
| 查证据 | GET /reuse-records/{id}/evidence | reuse_record.evidence_list | 已授权证据引用 |
| 迁移 | POST /business-assets/migrations/preview及commit | business_asset.migration_* | 预览、批次及逐项状态 |

knowledge_get默认projection=KNOWLEDGE，includeExecutionFacts默认false，显式请求事实仍须RECORD_READ。禁止搜索摘要、全文检索片段、向量召回、导出、executor.context、缓存或大模型摘要把运行事实重新混入默认知识通道。旧get用于历史审计时保留兼容，不再作为执行器默认上下文；返回schemaVersion和projection。

请求示意（拟议协议，非现有工具参数）：
```json
{"schemaVersion":"2.0","baseVersion":2,"knowledge":{"classification":{"platform":"米多大数据引擎","module":"智能营销","page":"创建活动","function":"创建营销活动"},"branches":[{"branchKey":"create","purpose":"完成创建","steps":[{"stepKey":"range","actionTemplate":"填写本轮数据中的起止流水号","inputBindings":["rangeStart","rangeEnd"]}],"expectedOutcome":"保存并可回查"}]},"supportRecordIds":["真实记录ID"],"requestId":"本次稳定请求键"}
```
示意不得原样发到当前MCP；服务端需发布正式schema及能力标识。

## 8. 写入流程、事务和校验

执行开始固定知识/配置/数据版本→逐步保存事实→上传真实证据→结束记录→提炼纯知识→校验→发布版本→关联依据→回读核对。失败运行也可产生有价值事实，不自动阻止新增有依据规则。

结构必填、类型、长度、参数绑定、分支/步骤键唯一、版本及证据归属为确定性硬校验。语义检测提示疑似实例值，提供path/code/message/suggestion，允许说明其属于稳定规则。不能凭正则或AI自动删除数字、覆盖正文或自动发布推断。

证据API返回真实ID；URL、路径、其他会话或组织证据拒绝。证据关联与记录保存尽可能事务提交；跨服务使用outbox及幂等补偿，失败可重试但不重复建记录。不宣称记录已关联直到回读确认。

知识发布使用baseVersion CAS；记录更新expectedRevision CAS；重复同键同体返回原结果，同键异体返回IDEMPOTENCY_CONFLICT。实际写入未知先查请求状态，不能重复创建。

## 9. 权限与错误协议

组织级资产按关联用户角色授权，sourceProjectId仅组织上下文及Token白名单；不允许跨组织猜ID。全部Token功能继承用户权限，不新增隐含Scope门槛。建议复用BUSINESS_ASSET读写及执行事实权限，新增记录权限需同步角色菜单、后端及MCP工具可见性。

知识读、事实读、秘密解析和证据下载分别控制。知识读授权不自动获得所有历史输入。秘密不进快照/审计正文；配置仅引用版本。附件下载实时复核授权，不能通过历史链接绕过。

统一错误 {code,message,details?,traceId}，用户提示安全可理解，技术细节写日志。可区分：KNOWLEDGE_SCHEMA_INVALID、INSTANCE_DATA_SUSPECTED、EVIDENCE_NOT_FOUND、EVIDENCE_OWNERSHIP_MISMATCH、SOURCE_SESSION_MISMATCH、RESOURCE_ACCESS_DENIED、VERSION_CONFLICT、IDEMPOTENCY_CONFLICT、RECORD_NOT_FOUND。对无读权限者避免泄露资源存在性，详细拒绝层级留服务端trace日志。

## 10. 前端完整交互

业务资产详情设“业务理解”“复用记录”“版本/依据”入口。知识编辑器只编辑知识字段，Markdown预览来自知识结构；实际输入等在独立记录页面编辑。列表显示记录次数和最近验证摘要，不拼入本轮事实。

编辑知识时校验并定位具体段落；保存草稿与发布分开；疑似实例值允许人工归类说明，迁移操作有可审阅前后对照。记录页可定位原始步骤、具体输入和截图；点击知识版本始终跳到执行时快照。

每页处理loading/empty/success/validation-error/permission-denied/network-error/server-error。失败保留用户输入和requestId，冲突提供读取最新及差异，不“吞错后成功”。搜索/分页/版本切换有可复现入口。界面区分预期终态与实际结论，禁止同名“最终结果”混用。

## 11. 历史迁移与兼容

扫描混存版本→只读预览拆分建议→人工或授权确认→创建独立记录→生成纯知识新版本→建立关联→核对全文/哈希/附件→切换默认指针。保留原版本，不改历史事实。

无法归属到真实run的数据标LEGACY_UNATTRIBUTED，记录来源版本和段落，不伪造session或执行ID。迁移任务逐项幂等、可暂停恢复、有审计；重复commit不重复创建。批次失败只回滚本批新关系及指针，不删除原文/证据；成功项能独立重试核验。

能力发布为schema2，旧客户端先警告/草稿隔离，不能将混存旧稿直接作为新知识发布；兼容窗口及截止日期由项目确定。向量索引重建只纳入纯知识，历史混存索引清理且回滚可恢复。

## 12. 实施顺序与发布

1. 仓库核查：建立真实前后端/表/MCP工具映射，补需求追踪与现有权限测试。
2. 数据契约及迁移：复用run，增加知识结构和版本关系，迁移脚本dry-run。
3. 服务与API：共用授权、CAS、幂等、证据关联及projection。
4. 前端入口：编辑/预览/记录/证据/迁移及全部失败状态。
5. MCP/执行器：能力发现、默认纯知识上下文、分开写记录；同步四个技能。
6. 灰度：先.net，使用两轮BDE独立数据验证，再按项目审批发布.cn。不可把本方案交付当作已上线。

配置开关可按组织启用结构校验和纯知识投影；数据库先增量兼容，不先删字段。回滚先停止新发布、恢复旧读取指针，保留新记录及索引快照；记录不可因回滚丢失。

## 13. 验收和验证

| 编号 | 验收场景 | 必要证据 |
| --- | --- | --- |
| T01 | step混入活动ID或实际流水号 | 返回准确位置，稳定数字规则不误拦 |
| T02 | 参数化step及稳定字数规则 | 发布、回读一致 |
| T03 | 同流程两次不同输入 | 两记录独立，知识不含实例值 |
| T04 | 失败及阻塞运行 | 事实保留，阻塞支持具体，不能伪报成功 |
| T05 | UI/MCP/搜索/向量/缓存默认读取 | 全部不返回两轮实例标记 |
| T06 | URL/其他附件/跨会话证据ID | 拒绝及明确安全错误；合法证据可回查 |
| T07 | 知识升级后读取旧记录 | 仍指向旧版本，证据完整 |
| T08 | 迁移重复提交/中断恢复 | 无重复、无丢失，未归属不伪造 |
| T09 | 只读/写/跨组织角色矩阵 | 页面、REST、MCP一致 |
| T10 | 并发更新、响应超时重试 | CAS冲突清晰，幂等无重复 |
| T11 | 数据已占用/版本改变 | 明确复用条件，不盲用历史输入 |
| T12 | SECRET配置及日志导出 | 不出现秘密值，只保留授权引用 |

实施时执行相关单元、后端集成、前端类型/lint/生产构建、后端打包、迁移dry-run、镜像构建、启动健康检查及E2E。命令须从实际仓库package.json/构建文件/compose配置核实，本方案未审计仓库，不能编造可执行命令。开发完成报告逐项记录真实命令、结果、未执行原因和风险。

本轮文档验证：Markdown引用及技能frontmatter校验，不代表平台测试通过。平台源码未修改，无数据库或容器产物。上线门槛：T01—T12通过、需求链路全部映射、必要构建/迁移/容器/E2E证据齐备。

## 14. 风险与限制

语义混存检测存在误报，采用结构硬约束+人工可审阅提示。已有资产格式多样迁移需保留来源。旧客户端可能回传混存内容，服务端必须隔离。运行事实可能含敏感数据，读取投影及权限不能只依赖提示词。平台独立记录能力未核实，技能提供诚实本地退路，不能冒称平台已支持。
