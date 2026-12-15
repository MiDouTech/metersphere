# @midoo/metersphere-mcp

MeterSphere Agent API 的 MCP 薄封装，供 Cursor、Claude Desktop 等 MCP 客户端调用。

**不含业务逻辑**，仅将 MCP Tool 请求转发到 MeterSphere REST API（`/api/agent/v1`）。

## 环境变量

| 变量 | 必填 | 说明 |
|------|------|------|
| `MS_BASE_URL` | 是 | MeterSphere 地址，如 `https://msp.ebcone.cn` |
| `MS_AGENT_TOKEN` | 是 | Agent Token，格式 `msat_xxx` |
| `MS_PROJECT_ID` | 是 | 默认项目 ID（创建新项目后建议在调用中显式传 projectId） |
| `MS_TEST_PLAN_ID` | 否 | 执行类操作的默认计划；用例库 search/get 不自动带入，查询计划上下文须显式传 testPlanId |

## MCP Tools

### 业务资产与执行器接入（0.10.0）

所有功能继承关联用户当前角色权限，旧 Token 无需追加功能 Scope；仍校验项目范围、资源归属和业务规则。先调用 `metersphere.executor.connect`，按照返回的 `assetProtocol` JSON 读取固定业务理解版本；探索或执行后，用 `metersphere.business_asset.upload` 上传完整文档、操作分支、依据和本次变化。同模块或关联流程更新同一文档，携带 `baseVersion` 和原会话来源；冲突保留为待合并版本。

执行过程中通过 `metersphere.executor.event` 上报观察，定期读取 `metersphere.executor.commands` 并响应纠正。业务变化需要替换本次上下文时，显式调用 `metersphere.executor.context.refresh`，填写原版本和原因；该操作留痕并通知执行器。新通道不依赖冻结动作或旧 Runner 租约。

敏感配置的真实值仅可由具有当前项目敏感配置解析权限的执行器，通过会话绑定接口按需获取；不要将密码写入文档、普通事件或日志。

### 原生接口使用约定（2026-10-30整改）

- 直接执行的projectId与创建/查询统一解析：内部ID、项目编号或精确项目名称；解析后仍检查当前项目和用例权限，重名需用ID消歧。
- 个人直接执行优先采用contract返回的effectiveEvidencePolicy：CASE级1～10张PNG/JPEG，一张可覆盖全部原步骤。旧policy保留作历史快照，其中逐步角色不覆盖当前有效规则。
- 普通缺陷附件使用原生 bug.attachment.upload.prepare（purpose=BUG_DETAIL/BUG_COMMENT）及 bug.attachment.upload.complete，得到临时 attachmentId 后调用 bug.attachment.attach。用例和缺陷附件均校验用户当前业务权限与资源归属，上传协议不能混用。
- 附件删除公开参数resourceId为所属用例/缺陷ID；attachmentId为该资源下附件关联ID或接口明确支持的文件ID，并要求confirm=true。
- bug.case.relate及bug.relate_case响应增加relations[{relationId,caseId,bugId,caseType}]；解除关联使用relationId，不使用caseId。
- human_request.create必须提交taskId、leaseId、leaseToken及原有请求字段；execution.events.batch必须提交leaseToken。仅真实有效的个人任务租约可调用，勿记录密钥到日志。
- HTTP503繁忙时串行或有界并发并作有限退避；查询可重试。写请求只按原requestId和原参数重试。出现IDEMPOTENCY_CONFLICT时先对账查询原请求结果，不能换ID掩盖不确定结果；新的独立业务操作才使用新ID。
- functional.search.query可能触发目录自动匹配；需要名称关键字过滤时明确使用filters.keyword，并阅读matchedBy和matchedModules。

以上为服务端原生工具契约；旧stdio客户端不保证注册全部原生工具，使用新增接口前应刷新服务器工具清单或升级客户端。

### 维护与执行历史（需要部署含这些工具的后端）

下列工具通过 `/api/mcp` 转发到原生工具，复用业务权限和幂等校验。
写工具必须传非空 `requestId`；同一次请求重试使用相同 ID 和完全相同的参数。

| Tool | 主要参数 |
| --- | --- |
| `metersphere.functional.execution.submit` | projectId、caseId、steps、evidenceIds、requestId；单张用例级图片可覆盖全部原步骤 |
| `metersphere.execution.search` | projectId；可选 keyword、status、createdAfter、createdBefore、current、pageSize |
| `metersphere.execution.preflight` | projectId、environmentProfileId、runnerType、requestId；取得恢复所需 preflightId |
| `metersphere.execution.checkpoint.resume` | taskId、checkpointId、resumeToken、preflightId、requestId |
| `metersphere.bug.transitions` | projectId、bugId |
| `metersphere.bug.transition` | projectId、bugId、transition、requestId |
| `metersphere.test_plan.get` | testPlanId；响应包含 updateTime |
| `metersphere.test_plan.update` | projectId、testPlanId、expectedUpdateTime、patch、requestId |
| `metersphere.test_plan.disassociate_cases` | projectId、testPlanId、associationIds、requestId |

- 旧 `functional.submit.batch` 直写已停用，不应调用。个人直接执行先读
  `functional.execution.contract`，覆盖每条原始步骤并提交有效用例图片；
  以 `effectiveEvidencePolicy` 为本次证据规则，原始 `policy` 是历史策略元数据。
  不要求每步截图、前后截图或客户端计算Hash；结构接受不证明业务实际执行正确。
- 历史查询只返回 PERSONAL_MCP / EXTERNAL_MCP_AGENT，包含终态，按创建时间、ID 倒序。
  时间条件为包含边界的 Unix 毫秒；页码从 1 开始，每页 1–100 条。平台托管任务不在此接口中。
- 断点恢复必须使用原断点恢复令牌及新的 PASSED 预检记录；不是 login-ready，不能跳过快照和状态校验。
- 缺陷 transition 对象必须有 transitionId、targetStatusId、expectedUpdateTime；可选 comment、override、overrideReason。
  流转仍受平台工作流角色和并发版本约束。
- 计划 patch 支持 name、description、tags、plannedStartTime、plannedEndTime、automaticStatusUpdate、repeatCase、passThreshold。
  未传字段保留；不接受 null，清空描述用空字符串、清空标签用空数组。
  已归档或存在执行中的计划不能维护。associationIds 是 `testPlanCaseId`，不是用例库 caseId。
  删除计划、移动分组/模块和修改计划状态不属于本组工具的编辑范围。

### 读 / 执行回写

用例查询结果包含只读字段 `lastExecuteUser`（最后执行人用户 ID）和
`lastExecuteUserName`（姓名）。适用于 `search_functional_cases`、
`get_functional_case`、`metersphere.test_plan.cases`，以及原生远程 MCP 的
`metersphere.functional.search/get`。不指定测试计划时读取用例库的最后执行人；
指定计划并匹配到关联用例时读取计划记录。`includeSteps: false` 仍返回这些字段。
未执行时值可为空；用户姓名不可解析时保留 ID，姓名可为空。
这些字段不是分配执行人 `executeUser`，也不是回写备注中的 `executedBy`。

| Tool | 说明 |
|------|------|
| `search_functional_cases` | 检索功能用例 |
| `get_functional_case` | 单条用例详情 |
| `submit_functional_result` | 回写计划内执行结果 |
| `submit_functional_results_batch` | 批量回写 |
| `metersphere.functional.execution.evidence.upload` | 暂存与用例及步骤绑定的截图，门禁通过后发布 |
| `list_modules` | 模块列表 |
| `get_exec_log` | 执行审计日志详情 |
| `metersphere.test_plan.search` | 检索测试计划 |
| `metersphere.test_plan.cases` | 获取测试计划功能用例 |
| `metersphere.execution.resolve` | 解析 AI 执行范围 |
| `metersphere.execution.create` | 创建 AI 执行任务 |
| `metersphere.execution.get` | 查询 AI 执行任务 |
| `metersphere.execution.events` | 读取 AI 执行事件 |
| `metersphere.execution.cancel` | 取消 AI 执行任务 |
| `metersphere.execution.resume` | 登录恢复后继续 AI 执行任务 |

### 写闭环（一期）

| Tool | 说明 |
|------|------|
| `create_project` | 创建项目并加初始成员 |
| `add_project_members` | 追加成员 |
| `create_functional_module` | 创建模块 |
| `create_functional_case` | 单条创建 |
| `batch_create_functional_cases` | 批量导入 Agent 生成用例 |
| `create_test_plan` | 创建真实计划及其关联评审，必填显式reviewSettings，可带caseIds；仍逐项校验当前业务权限 |
| `associate_test_plan_cases` | 关联用例到计划 |
| `create_case_review` | 创建评审 |
| `preview_linked_case_review` | 为已有未关联计划预览新评审，不创建业务对象；不接收独立caseIds |
| `confirm_linked_case_review` | 使用原requestId、previewId并显式acknowledged=true确认；服务端重验当前权限、服务授权及预览版本 |
| `associate_case_review_cases` | 关联用例到评审 |
| `search_bugs` | 检索缺陷（关键词/状态/处理人） |
| `get_bug` | 缺陷详情（含 customFields） |
| `create_bug` | 创建缺陷（可关联用例） |
| `update_bug` | 更新标题/描述/标签/自定义字段 |
| `relate_bug_case` | 缺陷补关联用例 |

缺陷读写均按关联用户当前项目角色校验，详细接口见 [MCP 缺陷接口使用文档](../docs/task/metersphere_agent/mcp-bug-api-usage.md)。

## 本地开发

```bash
cd metersphere-mcp
npm install
npm run build
npm start
```

## Cursor 配置

**推荐**：平台「系统设置 → Agent 集成」下载 MCP 包并复制 `mcp.json`。

也可手写：

```json
{
  "mcpServers": {
    "metersphere": {
      "command": "node",
      "args": ["metersphere-mcp/dist/index.js"],
      "env": {
        "MS_BASE_URL": "https://msp.ebcone.cn",
        "MS_AGENT_TOKEN": "msat_xxxx",
        "MS_PROJECT_ID": "your-project-id",
        "MS_TEST_PLAN_ID": "optional-plan-id"
      }
    }
  }
}
```

重新打包进平台（管理员）：

```bash
cd metersphere-mcp && npm run build
# 仓库根目录
powershell -ExecutionPolicy Bypass -File scripts/pack-metersphere-mcp.ps1
```

## 对话闭环示例

1. `create_project` → 得到 projectId  
2. 对话生成用例 → `batch_create_functional_cases`  
3. `create_test_plan` + caseIds；`create_case_review` + caseIds  
4. `search_functional_cases` → `metersphere.functional.execution.contract` → 外部执行 → `metersphere.functional.execution.evidence.upload` → `metersphere.functional.execution.submit`
5. 失败则 `create_bug`（带 caseId）；后续可用 `search_bugs` / `get_bug` / `update_bug` 跟踪与改状态

## 常见问题

| 现象 | 处理 |
|------|------|
| 401 Unauthorized | 检查 `MS_AGENT_TOKEN` |
| 403 权限不足 | 检查关联用户当前角色、项目范围及资源归属；无需追加 Token 功能 Scope |
| 429 Too Many Requests | Token 限流：全局 120/分钟；检索 30/分钟且间隔≥300ms；pageSize≤100 |
| 缺少 testPlanCaseId | 先关联测试计划再 search |
| 缺陷必填字段 | 传 `customFields` |

## 关联文档

- [缺陷 MCP 使用文档（AI 自配置）](../docs/task/metersphere_agent/mcp-bug-api-usage.md)
- [Cursor 接入指南](../docs/task/metersphere_agent/cursor-onboarding.md)
- [扩展方案](../docs/product_md/history/summary/MeterSphere-Agent对话闭环-扩展方案-2026-07-23.md)


### 全局质量门禁升级兼容性

启用平台统一门禁后，旧 `submit_functional_result` / `submit_functional_results_batch` 直写接口不再接受执行结果，返回 `QUALITY_LEGACY_SUBMIT_FORBIDDEN`。不能用旧工具提交“通过”来绕过门禁。执行器须转入平台任务认领、尝试绑定、证据上传、步骤结果及最终回写流程；仅上报事件或附件不构成验收通过。系统管理员通过 `/setting/system/quality-policy` 发布全平台统一规则；该管理能力不向 Agent Token 开放。


## 0.4.0 兼容变化

- 评审创建、关联必须提供稳定的 `requestId`；超时重试使用原键和原参数。
- 新增 `get_case_review` 及受控任务领取、租约续期、步骤事实、证据与终态工具。
- 不再注册 `submit_functional_result`、`submit_functional_results_batch`、`metersphere.functional.submit.batch`。旧直写由服务端拒绝；执行结果由质量门禁评估后回写。
- 领取响应丢失时先查询任务状态，不盲目重复领取。租约和上传凭证不得写入业务笔记或共享日志。
- 技能包契约版本为 1.1.0；该版本不承诺尚未开放的评审结论提交和 Excel 导入能力。实际能力以服务器 `tools/list` 为准。


## 0.5.1 用例库能力

- search_functional_cases 支持 projectId、identityType、标签 ANY/ALL、子目录范围、评审状态及版本筛选；默认读取用例库，分页响应保留 cases，并返回 current/pageSize/total/hasMore。
- 补充原生名称适配：functional.template.get、history.list、comments.list、attachments.list、case.update、comment.create、versions.list、overview.get、module.get/update/move（均带 metersphere. 前缀）。
- case.update 先读取 updateTime；customFields 使用字段 ID 到值的对象映射，不能提交执行结果字段。
- module.update/move 校验关联用户当前用例管理权限，不需要追加 Token Scope。module.get 返回 expectedUpdateTime 的来源；parentId=NONE 表示项目根目录。
- 技能包版本 1.2.1；实时分页不是完整快照导出。运行中删除确认、异步导入导出、普通附件上传下载、评论删除等仍需后续实现，以实时 tools/list 为准，不应猜测工具名调用。

- functional.comment.update 编辑本人评论正文，要求当前用户评论编辑权限、expectedUpdateTime 和 requestId；不重新通知，不修改回复关系和附件。网页编辑使用相同版本校验。
- functional.comments.list 返回 `{total,current,pageSize,list}`，根评论与回复独立分页（默认 10、最多 100）；传 `parentId` 获取指定根评论的回复页。根评论包含首 10 条回复及 `childTotal`。
- functional.comment.delete 要求 `projectId/caseId/commentId/expectedUpdateTime/requestId`；作者须具有当前评论权限，管理删除还须具有当前用例删除权限，无需单独 Token 授权。删除保留墓碑和回复，清空正文；旧版无版本删除请求会明确拒绝。
- 完整提取可用 `functional.snapshot.create({query})` 冻结用例库内容，再用 `snapshot.page` 续读，完成后 `snapshot.release`。有效期15分钟，最多10000条/50MiB，每Token同时5个；超限应缩小查询或使用文件导出。普通 search 仍实时查询；快照读取会重新授权，目标被删除后要求重建。
- 普通用例附件支持 `functional.attachment.upload.prepare`（项目、用途、文件名、类型、大小、SHA-256、requestId）与 `upload.complete`（uploadId及原文件）。Node 与原生 MCP complete 均只接受 base64，不读取本地路径；HTTP complete 接受 multipart。单文件5MiB、准备有效期15分钟、每Token有效准备额度50MiB。完成只产生临时attachmentId，仍需 attach/comment.create 关联；个人执行证据继续走独立 evidence.upload。
### 持久化导入、删除确认与执行归档

- `functional.import.precheck` 接收项目、base64 文件和稳定的 `requestId`，返回任务与逐项预检结果；检查后调用 `import.commit`，通过 `import.get` 分页读取实际进度。`import.stop` 保留已成功条目，`import.retry` 仅处理未成功条目。按关联用户当前用例导入权限校验，上限为 50MiB、10000 条逻辑用例，任务重试期限 24 小时。Node 与原生工具均不读取本地路径。预检不等于导入成功。
- `functional.case.delete_preview` 返回网页确认地址，用户本人选择取消、等待、停止或删除后，调用 `case.delete` / `case.batch_delete` 继续同一 `previewId`。按关联用户当前用例删除权限校验，最多100个目标版本，默认只处理 CURRENT；ALL 必须明确指定。不要代替用户确认。恢复使用 `case.restore` 并校验关联用户当前恢复权限，不会恢复已停止任务。
- `functional.archive.prepare` 接受已结束 TASK 或已接收 SUBMISSION 的来源 ID；`archive.get` 查看独立归档状态，失败后 `archive.retry` 不重新执行测试。按关联用户当前项目来源读取及归档权限校验。归档仍明确保留 `AGENT_REPORTED / STRUCTURE_ONLY_V1`，不代表独立业务核验。
- 有真实可复用业务数据时调用 `functional.archive.data`，每条提供 `sourceObjectId`、`reuseConditions`、`cleanupStatus` 和 `values`，另需项目文件新增权限。没有实际数据时不创建空数据资产。相同内容重放不会重复生成文档或数据集；不同内容不能覆盖同一次运行的原始归档。

# 个人 Agent 直接执行用例（0.8.0）

个人直接提交采用 `STRUCTURE_ONLY_V1`：要求原用例步骤至少覆盖一次，允许额外和重复步骤并原样保留。服务端冻结定义版本，按步骤位置覆盖，不比较 actual 与 expected 文字；提交方声明 SUCCESS、ERROR、BLOCKED 或 SKIP，汇总优先级为 ERROR、BLOCKED、SUCCESS、SKIP。

门禁继续检查权限、内容/策略摘要、证据角色与归属、图片有效性及容量。单次最多1000条记录、序号1..1000；额外序号不计入原步骤覆盖。重复同一步可引用同一证据 ID，正式附件只发布一次；跨步骤证据仍拒绝。ACCEPTED/PUBLISHED 表示结构被接收并保存声明结果，不代表独立证明实际执行或图片语义。无需外部内容核验服务；既有 NEEDS_REVIEW 历史不会自动发布。

平台创建 Token 时保留项目范围配置；执行、用例及附件操作统一继承关联用户当前角色，无需再选择功能权限预设。

1. contract 可选，用于获取步骤及支持范围；无需维护 contentHash/policyHash，stepNum 是原步骤数组从1开始的位置。
2. 执行后保存真实观察，使用 functional.execution.evidence.upload 或 import_url 上传至少一张本次用例图片，不要求逐步配图。Node 与原生工具均使用 base64，不读取本地路径；PNG/JPEG 单文件最多5MiB、最低64乘64像素、最多2000万像素。暂存24小时，单Token有效暂存额度50MiB。
3. submit 顶层传 evidenceIds（1～10张），每步传 stepNum、actual、SUCCESS、ERROR、BLOCKED 或 SKIP；不用每步 evidenceIds。原步骤不可遗漏，允许额外和重复记录。旧步骤级证据兼容合并去重。附件与结果同事务发布。
4. execution.get 回读结果；attachments.list 查文件标识，functional.attachment.read 读取图片，历史图片可传 submissionId。响应丢失用 operation.get 按原 requestId 查询；NOT_FOUND 不证明未执行，不要换新 key 重做。

相同操作重试使用相同 requestId 和参数；同号不同内容被拒绝。已发布证据不能用于新提交。附件删除关联不改历史执行事实，数据库备份需包含证据与报告表。


### 缺陷创建、导入和导出

- 创建前读取 `metersphere.bug.template.get`，按 fieldId 填写 `customFields`，包含项目合法的 `handleUser`。`status` 在新建时留空，由已发布工作流决定。`create_bug` 必须带 `requestId`。
- `metersphere.bug.export.columns` 查询可导出列；`metersphere.bug.export` 接受 `projectId, requestId, bugIds`（1..100），默认导出 ID、标题、内容三列的 ZIP/XLSX，可传 `exportColumns: [{key, columnType}]` 选择列（以 export.columns 返回值为准），返回 `downloadPath, size, expiresAt, sha256`。下载仍需同一 Token；24 小时过期，不关联到缺陷附件。需要关联用户当前项目导出权限。
- `metersphere.bug.import.preview` 接受 `projectId`、可选 `templateId` 和互斥的 `rows` 或 `fileName + base64`。XLSX 只允许一个工作表，首行列名 `title`, `description`, `handleUser`, `custom:<fieldId>`；title 必须存在。枚举填内部值，处理人填项目成员 ID。文件不超过5MiB，最多100条，禁止公式。
- `metersphere.bug.import.commit` 传相同导入内容、预检返回的 `previewHash` 和 `requestId`。返回每行 CREATED/FAILED 和总状态 SUCCEEDED/PARTIAL/FAILED；每行独立事务，使用同一 requestId 重试不会重复创建成功行。模板变化需重新预检；需要关联用户当前项目缺陷创建权限。重试幂等保留7天。
- 网页导出文件保留原有布局，不能假定可以直接原样回导；按上述稳定列头整理后再预检导入。第一版不批量导入附件、不更新同名既有缺陷、不同步第三方平台项目。第三方项目导入将在提交前拒绝，防止远端副作用与本地回滚不一致。

## 0.8.1 写入请求标识

创建目录、单条/批量创建用例必须提供调用方稳定的 `requestId`；同一业务请求重试复用原值，不自动生成新值。导出与这些创建工具采用 1–128 位 `A-Z a-z 0-9 _ . : -`。升级后重启 MCP 进程并在客户端刷新工具 schema；旧的外部连接器缓存不会随仓库提交自动刷新。

## 0.8.2 契约与版本核对

服务初始化声明的版本现在读取 package.json，修正此前包版本 0.8.1、服务仍声明 0.8.0 的不一致。构建后可运行 `node --test test/stdioContract.test.mjs`，实际启动 stdio 服务检查版本及工具列表。

客户端更新后应从实际 tools/list 核对：execution.submit 有用例级 evidenceIds，contentHash/policyHash 可选；evidence.upload 的 contentHash/stepNum/purpose 可选；创建用例和目录要求稳定 requestId。Node 包、远程服务和下载技能包有各自版本，不要求版本号相等，但参数语义必须一致。

本次代码准备 0.8.2 不代表已经发布 npm。发布前使用本地构建启动；发布后更新客户端绑定的实际包/端点，重新连接并刷新工具缓存。若刷新后仍看到旧 required 字段，应检查该连接器的工具定义来源，不能只靠重启后端认定已修复。

### 部分正文读取失败

原生接口与Node透传的用例检索结果可能包含`contentError`。`CASE_BODY_INVALID`表示历史正文异常；`CASE_CONTENT_READ_LIMIT`表示错误隔离达到读取预算，请缩小范围重试。该行的`steps`为null/缺省，并在顶层warnings中包含`错误码:caseId`；不能把它当作零步骤可执行用例。正常行仍返回正文，单条get仍明确失败。权限、对象消失和数据库异常不会被当作正文错误吞掉。


### 编辑与执行结果恢复（2026-11-16）

`metersphere.functional.case.update` 仅编辑定义，patch 明确列出 name/moduleId/prerequisite/description/tags/steps/customFields/priority；未知字段及错误类型返回 CASE_PATCH_FIELD_UNSUPPORTED / CASE_PATCH_TYPE_INVALID，并包含安全字段提示、nextAction 和 traceId。steps 中的历史 actualResult/executeResult 仅为兼容接受，不能替代正式执行提交。

执行流程：execution.contract → execution.evidence.upload → execution.submit → execution.get。一张用例级图片可覆盖全部原始步骤；优先阅读 effectiveEvidencePolicy。提交成功保留原有全关联未归档计划同步语义。

网络中断后使用 metersphere.operation.get，传原 toolName/requestId/projectId/caseId。NOT_FOUND 表示 UNKNOWN，不能据此换 requestId 重复写入。原请求重试必须保留相同参数；字段纠正属于新请求。REQUEST_IN_PROGRESS 的 retryAfterMs 为建议轮询间隔，不是预计完成时间。

后端 agent.mcp.observation.slow-threshold-ms 默认 1000；超过阈值记录工具总耗时，阶段超过 1000ms 记录警告。临时启用 io.metersphere.agent.service.AgentMcpTiming 的 DEBUG 可查看阶段时间。日志不包含参数或图片。SQL 总时间不能直接解释成锁等待，数据库等待需要独立采样。
# 缺陷图片读取（0.8.3）

`get_bug` 保留文字并透传正文 `images` 与真实附件 `attachmentImages` 索引。使用 `read_bug_image`，显式传入 `projectId`、`bugId` 和索引中的 `imageRef`，按需读取单图；返回原生 MCP image content 和原始字节 metadata。按关联用户当前项目缺陷读取权限和 Token 项目范围校验，无需追加功能 Scope。旧服务器缺能力时明确提示不支持，不下载 URL、不自动重试。

完整使用及回退说明见 [`mcp-bug-images.md`](../docs/task/metersphere_agent/mcp-bug-images.md)。新能力须经部署联测，不以本包构建通过代替实际环境或宿主验收。

### 公共配置（原生 MCP 与 stdio 同步提供）

Token 仅代表关联用户身份；所有新旧 Token 均按用户当前角色校验，无需重新签发或追加权限。Token 的停用、撤销、到期和项目范围继续生效。服务器工具目录提供完整功能列表，调用时按业务权限判断是否允许。

- `metersphere.shared_configuration.list/read`：检索和读取配置元数据，敏感值不回传。
- `metersphere.shared_configuration.save/batch`：保存新版本、批量导入；更新携带 `expectedVersion`，冲突须重新读取，不能盲目重试。
- `metersphere.shared_configuration.versions/select_version/retry_parse`：历史版本、切换后续会话使用版本、重试文档解析。
- `metersphere.shared_configuration.audits`：按 `projectId`、配置 `id` 查询审计元数据；可选 `page`（默认1，最多1000000）、`pageSize`（默认20，最多100）、`eventType`（SAVE / SELECT_VERSION / EXECUTOR_RESOLVE / RETRY_PARSE）、`version`。返回 `items/total/page/pageSize`，条目仅含记录ID、配置ID、版本、操作人、事件、时间及原因，不含配置内容。继承用户当前公共配置读取权限，不需要新增Token授权。查询本身不写审计，可用于比较重复选择当前版本前后的SELECT_VERSION总数。
- `metersphere.shared_configuration.resolve`：仅在已获准且运行中的执行会话读取固定版本；仍校验同一用户、Token、项目与配置归属。敏感结果禁止写入日志、报告或通用重放缓存。

具体字段以 `tools/list` 的输入结构为准。新增后端代码部署后刷新工具列表；stdio 使用者还需更新客户端以注册新增工具。

### Organization-global assets

`metersphere.data_asset.manage` exposes list/detail/content/versions, create/update/delete, batch/job/retry_job, upload/replace_upload, bounded download, and legacy inventory/import through the native MCP service. Pass `sourceProjectId` as an authorized organization context; it preserves Token project whitelist checks and does not filter global contents. All mutation actions require a stable `requestId` (native HTTP also accepts `Idempotency-Key`); read actions do not. Update/delete and replacement uploads also require `expectedRevision`. Retries recheck current identity, role, Token whitelist and resource ownership. Batch replay retains its original job and per-row results instead of repeating successful rows. Downloads use offset/chunkSize and return bounded Base64 chunks.

Business asset and shared configuration tools accept `sourceProjectId` or legacy `projectId`. Do not supply conflicting aliases. Execution sessions and relations still require their actual project. Existing valid Tokens use current linked user roles without additional feature scopes. The organization role must grant the relevant global asset permissions; source files and evidence keep their source project permissions. Native service validation, version conflicts, reference checks and safe errors remain authoritative.

Data asset uploads accept **30MiB source files and 100000 records**; Base64 input is bounded to 41943040 characters before decoding. Persisted expanded JSON and copied output have a separate 63MiB safety bound. Full records are retained and paginated (100 records/page); `records` returns immutable `versionId`, record keys and persistent organization-shared usage. `copy_records` accepts the displayed version and `recordKeys`, including previously used records. Only after the client clipboard succeeds, call `mark_records_used` with the same version/keys and stable `requestId`; retry that marker after network failure. Reusing a requestId with different content is rejected. Metadata-only versions preserve usage; changed records start unused and historical usage remains. These actions use the existing Token-linked user read permission and require no new Token scopes.

The opted-in data-asset/MCP HTTP JSON reader has a 64MiB total request budget and a 63MiB string bound; unrelated HTTP readers keep their existing limits. Malformed or oversized requests return a safe error and traceId. The existing business-write switch still blocks new MCP mutations while allowing reads.

Historical files are migrated automatically into the data asset page; users need not manually import them. Existing `legacy_inventory`/`legacy_import` actions remain compatible for older clients.

### 测试资产网页管理与表格数据解释

既有有效Token直接使用当前用户角色，以下能力不要求新增Token Scope。`sourceProjectId`仅选择组织上下文及Token项目白名单，不将组织公共资产缩小为该项目私有资产。

- `metersphere.business_asset.manage`：`list/evidence/legacy_inventory/versions/legacy_import/merge/select_version/archive`。归档与恢复使用同一`archive`动作及`archived: true/false`。修改必须提供`confirm: true`、稳定`requestId`及相应`revision/reason`；`merge.data`使用现有BusinessAssetSubmission协议，`data.projectId`须与sourceProjectId一致。
- `metersphere.test_asset.governance`：`import_guidance/categories/global_catalog/global_versions/metadata/category_create/category_update/category_delete/category_reorder/assign/batch_assign/source_governance`。`data`沿用对应网页HTTP请求体；批量归类的items可使用同组织且Token白名单允许的项目，并逐项检查当前资源权限。写动作要求明确confirm和稳定requestId。分类、来源、资源读取仍检查当前角色和归属。
- `metersphere.data_asset.manage`增加`preview_upload/legacy_auto_status/legacy_auto_run/system_items/restore_system_item/publish/limits/categories`。预览使用`fileName/base64/headerMode`并调用真实导入解析器，不创建资产。运行同步、恢复隔离项及发布要求confirm和稳定requestId；恢复另需expectedRevision。
- 上传与替换可提供`headerMode: "FIRST_ROW" | "NONE"`，默认NONE保留首行。创建/更新的`data.tabularSchema`可配置版本化表头，`records`响应包含`tabularSchema`和每行`fields`命名字段，并保留稳定recordKey及原始content。未知字段模式、空/重复列名由真实服务拒绝。

这些工具通过原生Streamable HTTP服务执行；写回执仅在当前身份、白名单、资源归属和业务规则仍有效时重放。出现不确定结果应以同requestId及完全相同参数重试，不要自动产生新的写请求标识。

`test_asset.governance import_guidance`返回与网页下载相同的六份案例完整文本及SHA256，并提供真实大小/行数、格式与表头规则。CSV/TXT逗号分列含表头案例均使用FIRST_ROW；TXT记录投影使用同一CSV解析规则。

治理工具的`publish_version`对应通用目录发布，`deprecate_version`对应版本停用（需要versionId）；均传assetType/id，可选projectId指定同组织且白名单允许的目标项目，默认sourceProjectId。需要当前目标项目TEST_ASSET_VERSION:MANAGE及该类型读取权限、confirm和稳定requestId；不会改写既有冻结snapshot。
# Testing assignment lifecycle

When a dedicated testing Agent accepts an actual testing assignment, discover the target server's `metersphere.executor.run` capability and START before reading materials. Pure consultation or case design does not register a test run. START calls the existing real executor connection internally; keep the returned sessionId and the original requestId after a lost response.

An explicitly new retest uses a new requestId and optional top-level previousSessionId pointing to the accessible previous run. GET returns that link and explicit submissionIds. Each material reference needs id and version or hash; title is optional. Incomplete reference objects are rejected.

UPDATE records the phase and materials; phase is required. Before actual testing, freeze real checkpoint keys in `data.scope`. Report checkpoint observations, failures and heartbeats through executor.event. FINISH supplies every checkpoint result (PASS/FAIL/NOT_EXECUTED with actual text and skipped reasons), an explicit verdict and retention text. Disconnection never creates a business verdict. Cancellation during preparation may use an empty result list with a real reason.

UPDATE, FINISH and KNOWLEDGE require `data.expectedRevision` from START/GET or the last successful response. Identical retries retain their original version and body. A version conflict requires rereading and reconciling, never blindly overwriting. Materials are immutable after execution starts; waiting does not erase that boundary. Source-specific record lists accept sourceType/sourceId, and SOURCE still returns authoritative facts when no independent record exists.

Direct execution submit accepts an optional sessionId; accepted submissions can also be associated through LINK_SUBMISSION. Association is checked against project, token and actor. Existing clients remain supported; unassociated submissions are displayed independently.

Facts and knowledge remain independent. `reuse_record.save` can have empty knowledgeRefs; fixed checkpoint identities and source authorization still apply. LIST queries all permitted sources without an asset filter; SOURCE reads authoritative source facts. External terminal runs are discovered by the existing archival queue and support functional.archive.prepare/get/retry with sourceType=EXTERNAL_SESSION. Retry archival without rerunning the test.

KNOWLEDGE records NO_CHANGE or a sourced CANDIDATE when appropriate. PUBLISHED requires assetId, versionId and publicationRequestId; the server verifies the same actor's publication receipt and reads that immutable version. No knowledge update is required when rules and workflow are unchanged. New tools inherit current user permissions without additional Token scopes. On an older server, report unsupported lifecycle capability and use real existing connections/events/records; do not claim deployment from package installation alone.

CANDIDATE also requires environment and baseline={assetId,versionId}, or baseline={newKnowledge:true} for genuinely new knowledge. Publish/readback failures are recorded separately as FAILED with safe reason and retained candidate context; keep any real publication receipt and query it before retrying publication. Never change the test outcome because a derived knowledge or archive operation fails.
# 运行收尾协议 v1.1（2026-12-09）

先发现目标环境 `metersphere.executor.run` 的 action schema；旧环境不支持以下动作时明确待同步，不将本工具包更新当作后端已部署。授权沿用当前用户角色、项目白名单和真实来源，无新增Token Scope。

- `HEARTBEAT`：每30秒；projectId/sessionId/requestId必填，不改变业务revision，终态不复活。
- `CHECKPOINT`：data={expectedRevision,completed:[检查点ID],nextStep?,unknownOperations:[原业务请求编号],reason}，保存后运行进入WAITING。
- `RECOVER`：data={expectedRevision,checkpointId,conditionsVerified:true,resolvedOperations:[{requestId,resolution}]}，覆盖全部未知操作且固定范围一致后恢复。仅改变运行状态，绝不重放资金/补发/发券等业务操作。
- `KNOWLEDGE_JOBS`：项目级游标分页，无需sessionId。返回授权来源范围内的待办，hasMore为true时包括空批次也继续分页。
- `KNOWLEDGE_CLAIM`：使用稳定requestId领取，requestId即leaseId，同Token身份+代次校验，不是额外授权凭据；租约120秒。
- `KNOWLEDGE_HEARTBEAT`：每30秒续租，data.leaseId必填；过期重新领取并GET当前revision。
- `KNOWLEDGE_RETRY`：data.expectedRevision必填；失败或历史未评估运行可重新入队，遵守nextRetryAt、最多5次领取。无权Token不能接管其他Token运行。
- `KNOWLEDGE`：assessmentVersion=2时NO_CHANGE必须包含basis、assessedScope；有效领取期间带leaseId；首次稳定知识用CANDIDATE baseline:{newKnowledge:true}。候选会释放租约，后续发布回写须GET并去掉旧leaseId；PUBLISHED仍须真实发布回执及固定版本回读。

FINISH原子保存结果与评估待办，不等待模型、不自动发布知识。测试结束不等于知识处理结束。独立执行记录knowledgeRefs为空时显示未关联知识资产，不称为已经复用知识。

### 测试数据治理协议（2026-12-11）

先发现目标后端 schema；工具包升级不代表后端已部署。授权沿用当前用户角色、项目白名单和资源归属，不增加 Token Scope。

`metersphere.functional.archive.data` 支持 `dataset={name,summary,purpose,usageInstructions,environmentRef,records}`。名称须为中文业务名称；每条记录包含 `recordKey,name,sourceObjectId,reusePurpose,reuseConditions,cleanupStatus,values`，可提供 UTC `validUntil`。`values` 为业务字段对象，`cleanupStatus=RETAINED` 表示对象仍保留。仅声明后续用途明确且符合条件的记录进入复用资产；一次性执行日志、已经清理的对象和无后续用途的返回值不提交为测试数据。

旧 `records` 参数继续兼容，但缺少复用声明时返回 `PENDING_CONFIRMATION`，保存在执行归档中，不自动生成可复用数据资产。`DONE` 仅代表归档完成，必须另看 `admissionStatus`；`DECLARED` 表示提交者声明，使用前仍需核对真实业务状态。不能自报 `VERIFIED`。同一归档不能通过修改参数覆盖既有事实。

`metersphere.data_asset.manage` 的 `list` 默认 `admissionStatus=REUSABLE`；治理时显式选择 `ALL` 或其他资格状态。`reuse_preview` 配合 `ids`（1～100项）只读返回缺项和建议。修正通过既有 `update` 提交 `expectedRevision`、完整原内容与 `reuse={purpose,usageInstructions,environmentRef,reuseConditions,cleanupStatus,status,validUntil}`，产生可追溯的新版本。新建时 root `sourceProjectId` 必填，`content` 使用 JSON 对象或数组，不要二次字符串化。

`UNAVAILABLE`、`EXPIRED` 不可再消费，`PENDING_CONFIRMATION` 可人工查看但不可发布为新执行数据；固定旧版本也不能绕过当前停用。已使用标记不等于不可复用。历史文件和冻结版本保留，不凭技术名称猜测用途、不自动删除。

完整示例与失败处理见 [测试数据治理参考](../skills/msp-business-asset-management/references/test-data-governance.md)。

有独立执行循环的Node宿主可显式引入 `@midoo/metersphere-mcp/dist/runSession.js` 的 `withRunHeartbeat(client,{projectId,sessionId},async(signal)=>{...})`。操作必须响应AbortSignal；心跳错误（包括MCP isError）会阻止开始或中止依赖连接的操作。退出前保存真实检查点；该辅助函数不自动接管任意Agent宿主，不自动重试业务写入。


# 执行完整度与流畅度协议 v1（2026-12-10）

先发现目标服务的 `metersphere.execution_flow.*` 九个工具，再选择接入。默认 OBSERVE；ADVISE 只在自然边界返回最多一条建议。普通建议失败、超时或被拒绝不停止业务。人工 commands/APPLIED/FAILED 保持原语义。无新增 Token Scope。

完整接入步骤、REST 路由、固定版本知识账本及包组合协议见 [执行流程协议](../docs/agent-guides/execution-flow-v1.md)。登记计划使用 `plan_save`（初始expectedRevision=0，分批登记后seal）；原始run.scope与必要步骤不能删减。真实用例的原始run.scope和itemKey用case:<caseId>绑定，并传caseId/caseHash，步骤expectedHash为原始expected UTF-8文本的SHA256。PENDING→READY→RUNNING→COMPLETED；全部必要步骤有真实观察回执，失败也能完整执行。局部阻塞用SUSPENDED保留缺失条件/恢复位置，继续独立就绪项，条件满足后提供resumeObservationRef回补。

独立Node宿主显式引入 `dist/executionFlowHost.js`：提供 `persistPending` 保存同键同体待同步请求，在用例结束/阻塞/恢复前/收尾前调用boundary。逐动作宿主显式调用recordActivity，最多50条或30秒批量上传；BOUNDARY_ONLY不会伪称自动观察。退出调用close清理定时器；保存nextSequence供恢复。createExecutionFlowHost不捕获任意Agent的其他工具调用。

`completion_review` 无遗漏、无未知副作用后，将 `planRevision` 和 `reviewHash` 分别放入FINISH的 `data.flowPlanRevision`、`data.completionReviewHash`。用户取消仍沿用CANCELED；建议不执行abort。`knowledgeReadLedger`要求正文实际存在、固定版本与授权上下文匹配，账号/项目切换后重新授权。`downloadFixedPackage`只下载并校验固定版本hash，不执行不受信任代码；经授权宿主负责解包和提供入口。组合器只接受声明契约及显式JSON Pointer绑定，不执行表达式；BUSINESS_WRITE响应未知时UNKNOWN，先回查，不重放。

开启建议前先观察并独立复核。页面展示原始范围与分母，受阻保留，用户排除单列。通过率不是准确率；缺独立样本返回UNKNOWN。旧服务或未接入宿主不自动获得这些能力。数据准备建设独立，不在此协议实现中。


审查后接口细节（含TEXT步骤position身份、逐项观察requestKey、未知操作核对、组合run(context,input,signal)、结果引用及完整progress envelope）以[执行流协议的实现契约补充](../docs/agent-guides/execution-flow-v1.md)为准。自由检查点的来源为HOST_DECLARED，不能称为已独立验证原始用例完整。组合complete代表检查执行完整，passed才表示所有断言通过；最终用例结果仍依据真实步骤回执提交。

## 手动调整用例执行状态

先发现以下工具，旧部署没有这些工具时请勿通过虚构步骤或截图改状态。使用当前 Token 关联用户的业务权限，无需增加 Scope。

1. 调用 `metersphere.functional.case.status.preview`，传入 `projectId`、`targets: [{caseId}]` 和 `status`。可选状态为 PENDING、SUCCESS、ERROR、BLOCKED、SKIP。计划内操作须在目标中同时指定 testPlanId 和 testPlanCaseId。仅传 caseId 会同步未归档计划，请检查完整影响范围。
2. 确认后调用 `metersphere.functional.case.status.update`，单条目标字段放在顶层，批量调用 `metersphere.functional.case.status.batch_update` 保留原 targets 数组（1 至 50 项）。同时传相同 projectId 和 status、预览返回的 statusVersion 作为 expectedStatusVersion、非空 reason、唯一 requestId 和 confirm=true。发生冲突须重新预览。手动调整不会创建执行证据。
3. 响应丢失时使用 `metersphere.operation.get` 和原工具全名、projectId、caseId、requestId 查回执。重试保持请求不变。调用 `metersphere.functional.case.status.history` 查看调整记录，page 从 1 开始，每页 20 条。

资产目录 `metersphere.asset.catalog.search` 使用 sourceProjectId 选择组织上下文，assetTypes 必填，例如 ["CASE"]，limit 为 1 至 100。

## 计划、评审和检查工具

以下名称均省略 `metersphere.` 前缀。所有工具都传 projectId，写入操作传 confirm=true 和唯一 requestId。执行任务和发出评审通知具有外部影响，响应丢失时核对实际报告或评审记录，不要以新请求重复启动。

| 工具 | 调用说明 |
|---|---|
| test_plan.start | 传 testPlanId，按平台默认串行模式启动，返回 reportId，不代表执行成功 |
| test_plan.finish | 传 testPlanId，按平台统计确认完成并生成结项报告，不强制覆盖状态、停止任务或归档 |
| test_plan.report.generate / get | 前者使用默认布局生成当前报告，后者按 testPlanId、reportId 读取摘要 |
| test_plan.progress / failed.cases | 传 testPlanId，统计功能用例结果，或按 page 查询失败和阻塞清单 |
| test_plan.assignee.batch | 传 testPlanId、testPlanCaseIds 和 userId，最多 100 条计划关联 |
| case_review.submit | 传 reviewId、caseId、status（PASS 或 UN_PASS）和纯文本 comment，按现有评审规则提交 |
| project.members.list / project.version.list | 按 page 查询成员或版本，每页 50 项 |
| project.permissions.get | 读取当前身份在用例、计划、评审、成员、版本上的关键角色权限，资源权限在操作时复核 |
| asset.health.check / asset.dependency.graph | 传 assetType、assetId，按页检查元数据与一层依赖，无法解析不等于资产不存在 |
| asset.duplicate.search | 按页扫描组织内已发布的同类型资产，返回同名或同内容哈希的候选，不自动合并 |

分页从 1 开始。重复检测按候选页过滤，空页也须检查 hasMore。资产扫描每次最多检查 50 个候选、最多 100 页。
