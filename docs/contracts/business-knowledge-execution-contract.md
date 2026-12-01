# 业务知识与执行事实统一契约（2026-12-01开发草稿）

当前为本地开发契约，尚未部署或正式验收；不可假定线上已支持。Token关联当前用户角色，不新增Scope；项目白名单、资源归属与事实来源权限持续校验。

默认search/get/knowledge_get/context只读可复用知识。新写入schemaVersion 3.0使用文档正文，见business-knowledge-schema3-example.json；2.0示例仅供历史读取。Markdown及1.0/2.0上传仅进入隔离草稿；原版本保留，不自动删除稳定数字。运行实例、实际输入、步骤、结论、证据另存reuse_record，关联真实TASK/SUBMISSION/EXTERNAL_SESSION及固定知识/配置/数据版本；LEGACY_UNATTRIBUTED不计真实执行。秘密仅配置引用，不复制resolve值。

Node与原生MCP同名代理：metersphere.business_asset.knowledge_get/validate/draft_save/drafts/draft_get/migration_preview/migration_commit/migration_status/migration_control/request_status；metersphere.reuse_record.save/get/list/evidence_list/evidence/request_status。所有工具sourceProjectId必填；业务请求正文放data，sourceProjectId/requestId在顶层并禁止正文冲突。记录保存和迁移提交/控制必须confirm=true；写入保留requestId，同键异体冲突，输入变化换key。knowledge_get不允许includeExecutionFacts=true，不返回executionRecords；知识不写supportRecordIds/supportSummaries等反向关联。

REST基址/business-assets/knowledge：POST /validate、/drafts、/publish；GET /drafts、/drafts/{id}；迁移POST /migrations/preview、/migrations/commit、/migrations/{id}/control，GET /migrations/{id}。预览人工对照sourceVersionId/sourceHash；提交含expectedRevision、requestId及items，knowledge/fragments/stableRuleJustifications人工确认。RUNNING不等于完成，PAUSE/RESUME控制每批最多5项；失败保留原文输入并按逐项状态恢复。

读取证据须真实evidenceId及原来源授权，不能将URL当证据ID。记录写入不能覆盖TASK/SUBMISSION原始结论。请求结果不确定先查request_status，未知结果不得直接生成新key重复写入。

### 多知识引用步骤身份（F01）

knowledgeRefs 多于一项时，每个 frozenStepKeys 元素必须为 JSON.stringify([assetId, versionId, branchKey, stepKey])；steps 每项同时提供这四个字段。evidenceRefs.stepKey 如提供，也使用同一复合串。单引用仍兼容局部 stepKey。前端按每项固定引用读取授权知识及 expectedCheckpoint，只生成预期模板，不生成实际执行结果；修改高级引用 JSON 后须重新加载固定步骤。

### 有界元数据分页（F05）

GET /reuse-records及reuse_record.list可传cursor；响应records、hasMore、nextCursor、totalExact=false、summaryScope=CURRENT_BATCH。total仅本批可见数，不是全历史总量。hasMore=true时将nextCursor原样传回，哪怕本批因授权过滤为空也可继续；不换成大page扫描历史，不在普通列表展开实际事实。每批最多100候选、逐项复核当前权限，显式get才读取事实。证据查询预算20；事实分页仅通过独立reuse_record.list读取。

### 2026-12-01纠正：禁止敏感上传与旧资产兼容

业务知识不接收密码、Token、Cookie及秘密实际值，不以加密替代拒绝；单次执行实际输入/输出放独立记录，知识保存参数/规则而非旧实例默认值。业务资产、草稿、迁移计划及复用补充记录的新写入为普通JSON，不需要事实密钥。历史已存在密文只读兼容，不能宣称无钥可解。人工Web按原READ/reader权限直接查看旧标题/分类/正文/分支/版本，迁移可选；Agent默认上下文仍不自动注入旧实例。原授权/Token白名单/CAS/幂等保持。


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
