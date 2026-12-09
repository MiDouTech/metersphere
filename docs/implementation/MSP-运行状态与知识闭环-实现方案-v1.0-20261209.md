# MSP 运行状态与知识闭环实现方案 v1.0

- 日期：2026-12-09。
- 文档分类：开发文档-草稿。实施授权来自本聊天，不冒称已获得协作文档库整版批准。
- 依据：本聊天关于知识未评估、执行器中断/失败、无资产却有复用记录、记录页排版四项需求，以及用户“整理为.md文档，然后实施”的授权。
- 基线：main `4416d13228`，生命周期实现 `83934c47ae`。
- 本文是实施设计；功能实现、测试与部署验收状态另行记录，不能将方案当作已实现。
- 实施及验证记录：[交付验证](run-knowledge-closure-20261209/delivery.md)、[独立审查](run-knowledge-closure-20261209/review.md)。
- 路径均相对仓库根目录；Java 业务类位于 `backend/services/agent-integration/src/main/java/io/metersphere/agent`。

## 1. 已核实原因

生产项目1746326435469262848查询知识为空。两条独立记录knowledgeRefs均为空，实际是执行事实。全量重测结果16通过、5失败、77未执行，知识为NO_CHANGE；41条重测4通过、3失败、34未执行，无KNOWLEDGE回执。另有运行只有开始和进入执行事件，没有收尾。查询TASK/SUBMISSION时SQL写死NULL knowledge_json，后端转NOT_ASSESSED，前端详情也填默认状态。SUBMISSION把提交用户ID当执行器显示。

原因包括：不同来源语义混合、知识处理依赖额外调用而可遗漏、失联缺少恢复闭环、列表隐藏分项结果；不能将业务缺陷等同于执行器异常，也不能声称已查明Agent进程停止的原因。

## 2. 架构及取舍

复用AgentRunLifecycleService、BusinessKnowledgeService、BusinessReuseRecordService。采用可靠评估待办+授权Agent处理，不能在数据库事务中调用模型。相比仅改文案，本方案补齐真实处理与恢复；相比重建执行平台，本方案保留现有身份、表、接口、知识发布和归档协议。

测试结果先可靠保存，知识处理独立跟踪；不因评估失败丢失测试结果，不强制每次发布资产。无旧知识不意味着无需评估，允许首次建立知识。保留旧路由、表名、MCP工具名，仅改用户可见标题为独立执行记录。

## 3. 需求追踪

|需求|前端|后端|数据/配置|验证|
|---|---|---|---|---|
|知识闭环|runs详情、待办操作|生命周期/评估任务/知识发布|评估任务表|结束入队、首次候选、无变化依据、发布回读、失败恢复|
|状态可信|runs列表及详情|批量摘要和关联查询|兼容新增摘要字段|混合结果、未关联、权限|
|失联恢复|运行详情、监控|心跳、等待、检查点、恢复|检查点表、等待字段|失联、终态不复活、范围冲突、未知操作不重放|
|独立事实与知识区分|独立执行记录|记录摘要|沿用原表|空引用、不泄露受限引用|
|上方操作下方条目|reuse-records及BusinessReuseRecords|扩展列表元数据|无|窄屏、分页、异步竞争、错误状态|

## 4. 状态及接口

保留phase/outcome；新增resultSummary={total,passed,failed,notExecuted}、connectionInfo={state,lastHeartbeatAt,timeoutSeconds}、executionHealth、knowledge={state,origin,assessmentRunId}、closure={facts,knowledge,complete}。没有异常上报只表示NO_REPORTED_ERROR，不能当成已验证健康。

知识结论仍存knowledge_json；任务表仅存调度。状态NOT_ASSESSED/PENDING/PROCESSING/NO_CHANGE/CANDIDATE/PUBLISHED/FAILED。候选表示评估完成但发布待处理，不能当作全部收尾完成。

沿用POST /execution-runs及metersphere.executor.run；扩展动作HEARTBEAT、CHECKPOINT、RECOVER、KNOWLEDGE_JOBS、KNOWLEDGE_CLAIM、KNOWLEDGE_HEARTBEAT、KNOWLEDGE_RETRY。统一原生MCP和Node工具包schema。

新增HTTP便利入口：GET /execution-runs/knowledge-jobs?projectId；POST /execution-runs/{id}/knowledge-job/claim、heartbeat、retry；POST /execution-runs/{id}/heartbeat、checkpoints、recover。写入体包含projectId、稳定requestId及data；不得从请求体覆盖路径sessionId/action。

HEARTBEAT每30秒上报，默认90秒超时，服务端时间，配置来源一致。心跳不增加业务revision、不逐次污染事件时间线、不改变WAITING、终态不复活。租约续租同样不改业务revision。

UPDATE/FINISH/KNOWLEDGE/CHECKPOINT/RECOVER使用expectedRevision。WAITING必须有reason、waitCategory、requiredSupport、recoverySteps。分类LOGIN_REQUIRED/DEVICE_REQUIRED/TEST_DATA_REQUIRED/EXTERNAL_RECEIPT_PENDING/ENVIRONMENT_UNAVAILABLE/OTHER。兼容旧客户端仅reason，标明信息未补齐。

KNOWLEDGE候选示例：

```json
{"action":"KNOWLEDGE","projectId":"真实项目ID","sessionId":"真实运行ID","requestId":"assessment-001","data":{"expectedRevision":8,"state":"CANDIDATE","reason":"首次整理已验证流程","baseline":{"newKnowledge":true},"difference":"稳定业务流程和规则","basis":"真实检查点及批准文档引用","environment":"适用版本及环境"}}
```

NO_CHANGE要求评估范围及依据；旧请求兼容已有reason，但标记旧契约。新客户端发送assessmentVersion=2，并必填basis、assessedScope。PUBLISHED必须校验发布回执和固定版本读取；不能由任意状态随意降级已发布结论，重评估保留审计。FAILED保存failureStage和安全错误分类。

结束事务：权限/幂等→锁运行/revision→校验范围与结果→保存结果和事件回执→如无评估结论，幂等创建PENDING任务→提交。入队失败则整体回滚并允许原键重试，不静默丢待办。

## 5. 文件及函数

|文件|改动|
|---|---|
|service/AgentRunLifecycleService.java|finish/get/list/assess/manage；心跳、检查点、恢复；关联知识查询和批量摘要|
|新增service/AgentRunKnowledgeJobService.java|enqueueIfRequired/claim/heartbeat/retry/list；身份、租约、过期和幂等|
|新增service/AgentRunPresentation.java|纯结果统计、连接语义及收尾判定|
|controller/AgentRunLifecycleController.java|上述HTTP入口，重用同一服务|
|tool/AgentRunLifecycleTools.java|动作schema及说明|
|service/BusinessReuseRecordService.java|summary增加标题、来源、时间、分项结果和引用计数；继续执行来源/引用权限检查|
|frontend/src/views/execution/runs.vue|删除默认知识状态，显示分项结果和真实来源，失联/等待/收尾及重试|
|frontend/src/views/execution/reuse-records.vue|页面操作及筛选在上，来源事实和记录在下|
|frontend/src/views/execution/components/BusinessReuseRecords.vue|条目标题、结果、关联、归档及详情；保留错误与分页|
|metersphere-mcp/src/tools/businessAssets.ts|兼容动作扩展|
|新增metersphere-mcp/src/runSession.ts|可供独立宿主调用的心跳循环、停止与错误反馈，不宣称任意宿主已接入|
|skills/msp-business-asset-management/references/execution-lifecycle.md|任务领取、首次知识、等待、检查点、恢复、结果不重放|

函数边界：finish(project,id,request,data)保持现有调用；enqueueIfRequired(project,id,now)同事务幂等；claim(project,id,request,data)原子锁定及租约；assess校验租约冲突和revision；heartbeat不改revision；saveCheckpoint校验固定范围哈希及已完成结果；recover检查原权限和检查点，仅恢复原运行，不执行业务操作。

## 6. 数据迁移

编号实施时按实际最大迁移编号分配，不假定固定编号空闲。

agent_run_knowledge_job：session_id主键、project_id、state、revision、attempts、next_retry_at、lease_owner、lease_expires_at、lease_token_hash、last_error_category、last_failure_stage、create_time、update_time。任务状态/时间和项目/状态索引。租约凭证不输出日志。

agent_run_checkpoint：session_id、checkpoint_id、request_id、scope_hash、payload_json、create_time；主键(session_id,checkpoint_id)，请求幂等。检查点保存已完成和下一步ID、脱敏业务对象引用、未知操作请求号及恢复条件，禁止秘密。

agent_run_lifecycle增加wait_json和checkpoint_id；已有scope/material/result/knowledge/revision继续复用。新增表不直接推断历史完成或知识结论。

## 7. 恢复与调度边界

租约原子领取、同请求重放、超时重新领取；领取者须有现有运行写权限，不能借领取取得别人运行权限。所有查询逐项检查授权。任务自动到期可重新领取，不自动声称评估失败或成功。失败重试有次数上限和退避，不无限循环；耗尽显式FAILED。

平台只提供可靠待办；实际Agent须轮询领取并完成评估。Node MCP薄封装不具备任意宿主生命周期控制，独立运行器可使用提供的循环，普通宿主按技能契约定时上报。退出尽力保存，失联由服务端派生。没有接入外部告警时如实说明。

恢复：核对原身份/范围/资料→读取检查点与已完成结果→查询未知操作真实结果→确认等待条件→恢复原运行。不能因恢复自动重发资金、补发、发券操作。未知结果未核实前禁止标记可安全续跑。

## 8. 列表、关联及页面

SUBMISSION通过agent_run_submission取真实父运行，查询时重新核对父运行权限；无关联显示UNLINKED。TASK尚无真实知识处理显示UNSUPPORTED，不能伪装为未评估。SUBMISSION用户ID放submittedBy；executorId仅真实执行器。列表结果、父关联及归档集中批查，避免逐行N+1。

独立记录summary增加title/sourceId/createdAt/resultSummary/knowledgeUsage/archiveState。knowledgeUsage NONE表示无引用，REFERENCED仅表示引用固定版本，不代表复用效果已经验证。继续沿用来源和引用权限，不返回受限知识标题。

页面顶层纵向布局，工具栏flex-wrap，长标题min-inline-size:0及overflow-wrap:anywhere；DOM顺序即视觉顺序，不用order重排交互。父页面筛选在上，组件操作在记录前；记录单列逐条列出，含名称、来源时间、分项统计、知识关联、归档状态和详情按钮。保持当前游标分页语义，不将本批数量当总数。

loading/empty/success/validation/permission/network/server状态沿用安全错误组件，项目切换及详情异步响应必须防串数据。

## 9. 历史处理

不自动改测试结果，不按时间接近补关联。历史未评估终态提供预览及显式幂等补评估；已NO_CHANGE保留原依据。长期失联交原执行者恢复或有权限用户确认停止，不伪造终态。无知识关联记录保持原样，不补造资产。

## 10. 安全诊断

Token关联用户当前角色，无新增Scope。保留项目白名单、资源归属、幂等、CAS和原发布确认。统一BusinessGovernanceException和现有错误包装，不裸露堆栈。诊断白名单：运行ID、阶段、耗时、稳定错误分类、重试次数、安全根因类型、经校验SQLState和错误码。不记Token、完整私密URL、密文、认证头、原异常消息或堆栈。

## 11. 执行计划与验收

采用executing-plans逐项执行，测试先失败后实现；本任务不提交旧工作区无关文件。

- [ ] 任务1：迁移、评估待办与首次知识规则。测试结束入队、事务回滚、并发领取、租约过期、幂等冲突、旧请求兼容、首次候选、发布回执。
- [ ] 任务2：心跳、等待、检查点及恢复。测试终态不复活、不改revision、范围篡改、权限、未知结果阻止恢复、等待条件核实。
- [ ] 任务3：统一摘要、提交关联及独立事实语义。测试混合统计、父运行权限、无关联、受限引用、分页。
- [ ] 任务4：原生MCP、Node工具包及技能契约一致。测试schema、HTTP路由、循环停止/错误、旧客户端。
- [ ] 任务5：记录页排版及运行详情操作。测试真实接口、窄屏、长标题、分页、项目切换、请求失败和重试。
- [ ] 任务6：完整验证与独立审查，修复复审后再提交。

验证：AgentRunLifecycleTests/AgentRunLifecycleMySqlTests/BusinessReuseRecordServiceTests及新增任务测试；Node包npm test；前端type:check、变更文件eslint、build；后端编译打包；真实MySQL迁移；应用启动健康检查；真实接口端到端。Docker镜像构建按用户要求不执行。正式部署验收等用户明确通知已部署后进行。

完成报告须记录实际命令、结果、未执行原因和风险；内部待办不等于已接入实际Agent，代码自测不等于已发布和已验收。
