# 业务知识与执行事实统一契约（2026-11-30开发草稿）

当前为本地开发契约，尚未部署或正式验收；不可假定线上已支持。Token关联当前用户角色，不新增Scope；项目白名单、资源归属与事实来源权限持续校验。

默认search/get/knowledge_get/context只读可复用知识。schemaVersion 2.0使用classification与branches，见business-knowledge-schema2-example.json。Markdown及1.0仅进入隔离草稿；原版本保留，不自动删除稳定数字。运行实例、实际输入、步骤、结论、证据另存reuse_record，关联真实TASK/SUBMISSION/EXTERNAL_SESSION及固定知识/配置/数据版本；LEGACY_UNATTRIBUTED不计真实执行。秘密仅配置引用，不复制resolve值。

Node与原生MCP同名代理：metersphere.business_asset.knowledge_get/validate/draft_save/drafts/draft_get/migration_preview/migration_commit/migration_status/migration_control/request_status；metersphere.reuse_record.save/get/list/evidence_list/evidence/request_status。所有工具sourceProjectId必填；业务请求正文放data，sourceProjectId/requestId在顶层并禁止正文冲突。记录保存和迁移提交/控制必须confirm=true；写入保留requestId，同键异体冲突，输入变化换key。知识get的includeExecutionFacts仅显式开启且仍校验来源权限。

REST基址/business-assets/knowledge：POST /validate、/drafts、/publish；GET /drafts、/drafts/{id}；迁移POST /migrations/preview、/migrations/commit、/migrations/{id}/control，GET /migrations/{id}。预览人工对照sourceVersionId/sourceHash；提交含expectedRevision、requestId及items，knowledge/fragments/stableRuleJustifications人工确认。RUNNING不等于完成，PAUSE/RESUME控制每批最多5项；失败保留原文输入并按逐项状态恢复。

读取证据须真实evidenceId及原来源授权，不能将URL当证据ID。记录写入不能覆盖TASK/SUBMISSION原始结论。请求结果不确定先查request_status，未知结果不得直接生成新key重复写入。

### 多知识引用步骤身份（F01）

knowledgeRefs 多于一项时，每个 frozenStepKeys 元素必须为 JSON.stringify([assetId, versionId, branchKey, stepKey])；steps 每项同时提供这四个字段。evidenceRefs.stepKey 如提供，也使用同一复合串。单引用仍兼容局部 stepKey。前端按每项固定引用读取授权知识及 expectedCheckpoint，只生成预期模板，不生成实际执行结果；修改高级引用 JSON 后须重新加载固定步骤。

### 有界元数据分页（F05）

GET /reuse-records及reuse_record.list可传cursor；响应records、hasMore、nextCursor、totalExact=false、summaryScope=CURRENT_BATCH。total仅本批可见数，不是全历史总量。hasMore=true时将nextCursor原样传回，哪怕本批因授权过滤为空也可继续；不换成大page扫描历史，不在普通列表展开实际事实。每批最多100候选、逐项复核当前权限，显式get才读取事实。知识摘要summaryScope=LATEST_100_CANDIDATES明确最近100候选范围，非全历史精确统计；证据查询预算20。knowledge_get显式事实的recordNextCursor/recordHasMore可用于独立record.list继续读取。

### 2026-12-01纠正：禁止敏感上传与旧资产兼容

业务知识不接收密码、Token、Cookie及秘密实际值，不以加密替代拒绝；单次执行实际输入/输出放独立记录，知识保存参数/规则而非旧实例默认值。业务资产、草稿、迁移计划及复用补充记录的新写入为普通JSON，不需要事实密钥。历史已存在密文只读兼容，不能宣称无钥可解。人工Web按原READ/reader权限直接查看旧标题/分类/正文/分支/版本，迁移可选；Agent默认上下文仍不自动注入旧实例。原授权/Token白名单/CAS/幂等保持。
