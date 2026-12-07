# 专职测试 Agent 的运行闭环

版本：1.0，2026-12-07。契约随代码交付；仅在目标环境实际发现 `metersphere.executor.run` 及其 action schema 后使用，不将本机更新当作线上已部署。

## 何时登记

固定职责、当前任务、已接受上下文共同确定是否接受了一项实际测试工作，不匹配“执行用例”等关键词。专职测试 Agent 接受职责内测试任务时，在阅读资料和准备环境之前登记；纯咨询、资料整理、用例设计不登记测试运行。平台托管任务复用 executionId，不重复创建外部会话。

项目尚未确定时本地记录待登记任务；核对真实授权项目后同步，不随便选项目。MSP 不可用时独立保存脱敏事实及待同步状态，不能声称已有线上记录。此规则不扩大业务操作权限。

## 已发布能力的调用次序

1. `executor.run` action=START，传 projectId、executorId、稳定 requestId、title。它在同 Token 下调用真实 executor.connect；返回 sessionId、PREPARING 和 UNKNOWN。保存身份；恢复或响应丢失时复用原始参数与 requestId，不新建任务。明确重新测试时使用新 requestId，并以可访问的真实 previousSessionId 引用前次运行；不能把重测当作恢复，也不能编造前次身份。
2. 阅读需求、用例、知识和配置，核对环境、角色、版本。UPDATE 的 data.phase 必填；准备阶段使用 data={phase:'PREPARING',materials:[{id,version,title?}]}，每项必须有真实 id 和 version 或 hash，可选 title。保存可公开的资料引用，不能传空对象、null 或只有名称的字符串。均为 Agent 声明，不冒称平台已核验外部文档。
3. UPDATE 的 data={phase:'EXECUTING',scope:['check-1',...] } 固定检查点标识。标识跨重试稳定，范围不能静默替换。没有可执行检查点时先明确任务范围；不能为了结束捏造检查点。
4. `executor.event` 上报关键检查点、观察、异常及心跳；拉取 commands 并响应纠正。等待人工或环境时 UPDATE phase=WAITING 且 reason 必填。恢复使用原 sessionId，UPDATE EXECUTING。不上传秘密，不在事件重复存整份详细事实。

事件重试沿用原 requestKey 与原正文；服务端为新事件分配会话内递增 eventSequence，历史无序号事件保留未知。通过既有事件分页入口读取顺序，不按客户端时间或随机事件 ID 推断先后；响应丢失不换键补发。
5. 执行中保存真实事实。直接用例提交可传 sessionId 自动关联；已有提交也可通过 LINK_SUBMISSION 的 data.submissionId 显式关联。只允许真实、同项目、同 Token/用户且已接受的提交。须在结束前完成关联。
6. 用 `reuse_record.save` 单独保存实际输入、步骤、预期快照、证据、业务输出、异常及留存。调用外层包含 sourceProjectId、requestId、confirm:true；data 包含 sourceType:'EXTERNAL_SESSION'、sourceId:sessionId、expectedRevision:0、status 和事实正文（修订时带 recordId、expectedRevision、revisionReason）。knowledgeRefs 可为空；此时 frozenStepKeys 使用本次真实检查点标识，终态 steps 必须完整覆盖，保留每次 attempt 及起止时间。已有知识引用仍固定版本和复合步骤身份。无新增知识不妨碍保存事实。完整事实字段及证据契约见同目录 mcp-contract.md；返回 recordId/revision 后回读核验。
7. FINISH 的 data 包含 outcome、results、retention。每个 result={key,result:'PASS'|'FAIL'|'NOT_EXECUTED',actual,reason?}，覆盖全部 scope；NOT_EXECUTED 必须有原因。SUCCESS 不得含失败或未执行；FAILED 必须有失败检查点；CANCELED/BLOCKED 必须有 reason，BLOCKED 另需 requiredSupport、recoverySteps。FINISH 只结束测试，不代表派生文档归档或知识发布成功。
8. GET 回读原 sessionId、测试终态、结果、previousSessionId 和 submissionIds。LIST 可不带业务资产分页查询。SOURCE 可按 sourceType/sourceId 回读原事实；关联提交须逐个读取真实 SUBMISSION 来源，不能用关联 ID 代替执行事实。独立记录另用 reuse_record.get 回读正文和证据归属，不能只检查用例结果。
9. 结束外部运行会被现有归档队列发现；也可 functional.archive.prepare(sourceType=EXTERNAL_SESSION,sourceId=sessionId)，保存 archiveId，用 get 回读 DONE 和 documentId。PENDING/FAILED 分别说明；失败仅 retry 归档，不重跑业务测试。后台心跳不证明业务进展，超时只说明连接中断。

所有写入复用稳定 requestId；同键不同内容为冲突。结束响应丢失用 GET 查终态，再按原键重试。GET 是当前状态恢复，不伪装成旧请求的时间快照。待同步本地记录不含凭据、认证头、完整私密 URL。

UPDATE、FINISH、KNOWLEDGE 的 data.expectedRevision 必填，使用 START/GET 或上次成功响应返回的 revision。版本冲突先回读、保留原输入并检查变更；不能盲目换版本覆盖。相同请求重试保留原 expectedRevision 和正文；服务端先核对幂等回执。开始执行后资料引用与范围固定，WAITING 不允许把运行回退为 PREPARING；新基准需要独立的新运行。准备阶段的资料修订和知识处理过程另留操作审计。

GET 默认只返回最近50条操作审计摘要；需核对某次写入原文时，RECEIPT(projectId,sessionId,requestId) 单独回读该请求。UNKNOWN 表示没有找到回执，不证明没有执行；仍须检查当前运行状态再按原键恢复。不要通过一次GET拉取全部历史正文。

所有 run 调用都必填 projectId；除 START/LIST/SOURCE 外必填真实 sessionId。读取资料阶段取消、尚未固定范围时，允许 FINISH outcome=CANCELED、results:[]、retention:'尚未操作业务数据' 并填写 reason；外部条件无法继续时可 BLOCKED，并补 requiredSupport/recoverySteps。此时准备资料和结束原因由运行事实及归档保存，不为满足独立复用记录的非空冻结步骤要求伪造检查点。已有真实检查点的运行仍须逐项交代。

reuse_record.list 的 assetId 可省略；可同时传 sourceType/sourceId 定向读取当前来源的记录。没有独立记录时，executor.run SOURCE(projectId,sourceType,sourceId) 仍可读取授权的原始运行事实；不把空关联列表解释为没有执行。

commands 使用 metersphere.executor.commands(projectId,sessionId)，响应使用 metersphere.executor.respond(projectId,sessionId,commandId,outcome:'APPLIED'|'FAILED',category)。FINISH 的 retention 是非空安全文本；独立事实的 retention 按其原 schema 保存结构化数据，二者不混用。归档查询为 metersphere.functional.archive.get(projectId,archiveId)，失败重试为 metersphere.functional.archive.retry(projectId,archiveId)。KNOWLEDGE 可在事实保存后独立处理，不阻止 FINISH 或事实归档。

## 按需知识评估

运行事实保存后，与实际引用版本比较：实例 ID/日期/账号变化为 NO_CHANGE；稳定流程或规则差异为 CANDIDATE，记录 difference、basis、适用范围和待确认项。权限、配置差异及疑似缺陷不直接覆盖知识。

通过 KNOWLEDGE 的 data.state/data.reason 记录处理结果。CANDIDATE 必须有 difference、basis、environment（适用环境），以及 baseline={assetId,versionId} 原知识固定版本；首次建立知识时显式使用 baseline={newKnowledge:true}，不能同时声明旧版本。原版本仍需有读取权限，不从实际结果反推或编造基线。发布按原业务资产确认规则执行。PUBLISHED 需要 assetId、versionId、publicationRequestId，服务端核对同一用户发布回执并回读该版本。发布 source.taskId 仍是真实 sessionId，executorId 保持一致。知识正文不嵌入运行事实。

发布失败或发布后版本回读失败时，回读当前运行 revision，再用新的稳定 requestId 调 KNOWLEDGE，data={expectedRevision,state:'FAILED',reason:安全失败原因,baseline:原候选基线,difference:原差异,basis:原依据,environment:原适用环境}。若已有真实发布回执，额外保留 assetId/versionId/publicationRequestId，不记 PUBLISHED；原 CANDIDATE 操作也可按 RECEIPT 回读。先查真实发布请求回执和已知版本，再重试读取，不换请求键盲目重复发布。事实记录与测试终态不修改；恢复成功后另提交经发布回执和版本回读校验的 PUBLISHED。

## 不支持的新服务如何处理

目标环境没有 run 工具时，可使用真实 executor.connect/event 和已有独立事实能力，明确报告“生命周期新协议未部署”，本地留存缺失部分。不能伪造成功、自动推测终态或使用方案中的接口名强行调用。

## 专职 Agent 固定指令接入模板

将以下语义加入实际 Agent 的固定指令来源，保留其原有职责和权限：

> 接受职责内实际测试工作时，主动读取业务资产管理技能的 execution-lifecycle 契约，从准备阶段登记真实运行；不要求用户重复说“执行用例”。纯咨询/设计任务除外。关键过程上报，终态显式提交，事实与知识分别归档回读。连接中断不等于测试结束。能力缺失如实记录待同步，不编造历史事实。

宿主支持任务启动/退出钩子时可调用同一协议增强登记和异常留痕；必须先确认真实宿主能力，不通过修改未知 Agent 配置假装已经集成。
