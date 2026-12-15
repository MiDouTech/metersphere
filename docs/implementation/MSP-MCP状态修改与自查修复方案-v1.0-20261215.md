# MSP MCP 状态修改与自查修复方案

2026-12-15 · v1.0 正式稿 · 测试环境 .net · 代码核对基线 metersphere/main 3289a2f3db。当前工作区另有未合并的四结果改动，不能据此判断部署版本。本文的新增工具均为目标契约。

## 需求与验收

|优先级与需求|前端入口和行为|后端及 MCP|数据变更|验收|
|---|---|---|---|---|
|P1 任意合法执行状态互转|功能用例列表、详情、计划关联用例显示状态和来源|新增 functional.case.status.update，复用执行权限和操作回执|结果字段、调整记录、当前结果来源，保留历史证据|五种状态 25 组转换，计划内外分别执行|
|P1 正文异常|列表保留可读字段，详情提示修复途径|functional.search/get 共用解析和错误分类|先只读诊断，再按版本修复|9 条异常和 2 条正常对照|
|P2 计划计数|计划列表、详情、清单显示相同的有效数|test.plan.search/get/cases 同一可见性条件|先查差异，无自动删除|9 个计划逐一对账|
|P2 资产目录参数|接入文档和调用示例明确必填项|asset.catalog.search 原生 Schema 与 Node 校验一致|无迁移|合法调用成功，缺参返回字段级错误|
|P2 权限测试|菜单、路由、直接访问及按钮按实际角色核验|服务端独立鉴权|不新增 Token Scope|管理员、授权成员、无权限成员逐项验证|

## 1. 状态修改

线上 functional.case.update 只允许编辑定义。functional.execution.submit 的步骤只允许 SUCCESS、ERROR，AgentDirectExecutionService 旧版聚合只有失败和成功两种结果。submit_v2 支持阻塞断言，仍需实际执行、证据和哈希。直接修改状态需要独立语义。

新增 metersphere.functional.case.status.update，以下为示例，部署后可用。

```json
{
  "projectId": "<项目ID>",
  "caseId": "<用例ID>",
  "status": "BLOCKED",
  "reason": "测试环境登录服务不可用",
  "expectedStatusVersion": "<查询返回的状态版本>",
  "requestId": "<本次操作唯一ID>",
  "confirm": true
}
```

- 支持 PENDING 未执行、SUCCESS 成功、ERROR 失败、BLOCKED 阻塞、SKIP 跳过。允许任意两种互转。仅接受平台枚举，不改变评审、生命周期、任务状态。不把 FAKE_ERROR 自动映射为跳过。
- 用例库与计划上下文分开。计划内同时传 testPlanId 和 testPlanCaseId，校验项目、计划、关联行及用例，禁止只传其一。计划内仅调整指定关联，遵守已归档和冻结规则。用例库现有 FunctionalCaseService.syncAssociatedPlanCaseExec 会同步关联计划，写前预览同步范围，校验所有受影响对象的权限和可写状态，确认绑定范围版本，发生变化则拒绝并重新预览。不能静默批量覆盖。
- functional.get、functional.search 和 test.plan.cases 返回 statusVersion、状态来源及最终状态。版本须覆盖所有结果写入路径，不能只用定义修改时间。校验当前用户执行权限、Token 有效性、项目白名单和资源归属。操作者由服务端确定。
- 用同一事务锁定目标、复核版本、修改状态、写入历史和幂等回执。相同请求重放原回执，同键异参拒绝。相同状态不重复写日志，版本冲突返回可重新读取的业务错误。回执含原状态、新状态、影响数、版本、操作 ID、traceId。超时按 requestId 查 operation.get。
- 调整来源标记为 MANUAL_ADJUSTMENT，记录原因、操作者和调整时间。PENDING 清空当前执行人、执行时间和步骤结果展示，不删除历史。其他调整不得伪造步骤、执行证据或已验证结论。核对 AgentDirectExecutionViewProvider 和 agent_case_current_execution，防止旧提交覆盖调整状态或旧截图被当作本次证据。新真实执行可再次更新当前状态。报表区分人工标记与实际执行。
- 优先复用现有审计、版本和回执存储。若不能保存来源或并发版本，追加迁移并验证旧数据默认值、回滚及索引。原生工具注册、Node Zod、接入说明和前端枚举同时更新。状态调整不依赖用例正文反序列化，异常正文仍保留诊断标志。
- 真实执行另行兼容旧版步骤 SUCCESS、ERROR、BLOCKED、SKIP，聚合顺序为失败优先，其次阻塞、有成功则成功、全跳过才跳过。同步修改工具 Schema、服务端校验、聚合和 Node，防止只放开参数后误记成功。未执行通过状态重置或 V2 的 NOT_EXECUTED 表达。保留 V2 断言优先级和证据规则。

## 2. 既有异常处置

1. MSP需求验收-20261023 的 100016 至 100024 列表标记 CASE_BODY_INVALID，详情失败。对照 100009、100011。按 traceId f94cfb8d-831c-4185-97ed-cb0dd9cdf342 查解析阶段，区分空正文、历史结构、编码和关联版本问题。只对可无损转换的记录生成前后差异，备份后按版本提交并回读，无法还原时保留原始记录，禁止自动填空步骤。详情返回安全摘要、错误分类和 traceId。
2. 计划 1710884880739475461 的关联数 12、清单 11。AgentExecutionMapper.xml 和 AgentTestPlanWriteService 对关联行计数，AgentFunctionalCaseSearchService 通过用例清单查询。对比关联 ID 集合，依次核对删除、版本、重复和权限过滤。按同一快照和同一权限计算有效数，正文异常仍可列出。无权用户不能由差额推断隐藏记录。该差额与 9 条异常不能直接画等号。
3. 资产目录首次调用遗漏 assetTypes 并误用 pageSize。四个原项目以 sourceProjectId、assetTypes=["CASE"]、limit=5 复测均返回 5 条。组织级目录不按项目过滤。BuiltinAgentMcpToolConfig 应把必填字段和 limit 范围明确暴露给客户端，缺参、空数组、未知类型、越界参数返回参数错误，避免 AI_EXECUTION_INTERNAL_ERROR。旧 projectId 保持兼容。
4. 核对 verify-admin-draft-contracts.mjs 中 Agent、测试资产、用例生成和自动化执行四条断言与现行权限矩阵。管理员专属项保留强约束，业务权限项改为正反角色测试。禁止为让脚本通过而放宽权限或删除断言。

## 3. 回归及交付

- 状态矩阵在隔离项目执行 50 组，逐项核对 MCP、页面、筛选、计划统计、历史。加测跨项目、只读用户、错误关联、归档、缺确认、同键重放、并发真实执行、回执丢失和事务中途故障。验证旧证据未串用、未改评审、未产生虚假执行。
- 注入正文解析失败和数据库写入失败。日志仅记录时间、事件、阶段、稳定分类、安全根因类型、traceId 及合法 SQLState 和错误码，不输出正文、原因原文、凭据或原始异常。验证事务回滚和前端安全提示。
- 开发验证在仓库根执行 .\mvnw.cmd -pl backend/services/agent-integration -am test、npm.cmd --prefix metersphere-mcp test、npm.cmd --prefix frontend run test:admin-draft-contracts、npm.cmd --prefix frontend run test:permission-resources。另需真实数据库迁移与集成测试、前端构建及登录态端到端回归。本文不代表以上验证已通过。
- 后续扩展优先提供项目成员与有效权限查询、计划进度与失败清单、评审提交、资产引用检查。先核对通用管理接口已有动作，避免重复注册。批量调整复用单条状态规则，先预览每条影响再确认。

## 4. 实施边界与交付顺序

批准依据为 2026-12-15 当前会话“允许按当前方案执行”。批准范围为 v0.1 及同轮说明，本文补充验收细节。正式稿不代表代码上线或测试通过。

第一阶段实现上表五项及批量状态修改。四个工具统一前缀 metersphere.functional.case.status。preview 接收项目、目标列表和目标状态，返回影响范围和版本。update 为单条，batch_update 为同项目同目标状态批量，重复目标、部分无权或版本变化均整批拒绝。history 按目标分页读取调整记录。用例与计划关联 ID 均使用字符串。确认绑定项目、对象、状态和预览版本。重试不得覆盖后来执行结果。

第二阶段覆盖计划启动结束、进度及失败清单、分配执行人、报告生成读取和评审提交。以计划、评审页面对应服务为准，复用既有状态机，验证归档、权限、状态冲突及重复提交。

第三阶段覆盖项目成员、有效权限、版本、资产健康与重复检测、依赖分析。以项目管理和资产页面对应服务为准，验证跨项目隔离、不可见资源过滤及分页。新增能力统一继承当前身份，不增加 Scope。

每阶段须记录实现位置、回归命令、结果及未验证风险。测试只使用隔离数据，历史异常先诊断再修复，不自动覆盖真实记录。开发差异经独立审查后方可提交，正式验收等待部署通知。
