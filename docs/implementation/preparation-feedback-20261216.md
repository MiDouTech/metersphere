# 数据准备路线反馈开发记录（草稿）

| 需求 | 入口 | 实现 | 原生接口 | 数据与配置 | 验证 |
| --- | --- | --- | --- | --- | --- |
| 批量实测 | MCP prepare_data 的 create_batch、check_batch | 以审批绑定、写入标记和独立回查核对数量及归属，按请求去重 | contract_v2、project.permissions.get、审批中的业务接口 | 仅本机脱敏样本，无表变更 | 成功、失败、未知写入、回查去重 |
| 前端和数据库经验 | prepare_data 的 feedback | 核对用户确认、证据摘要、当前可用方法、版本和缺口 | contract_v2、project.permissions.get | 本地隔离，证据原文不上传 | 越权、跨环境、过期、重放 |
| 排序 | prepare_data 的 plan | 先校验服务端候选，在原范围内按实测排序 | contract_v2、project.permissions.get | 容量、时效和权重上限 | 冷启动、旧版本、身份隔离、异常回退 |

保持 Token 角色、白名单、审批和业务写入边界。反馈不授权执行，不写公共配置，不认定测试数据业务状态合格。异常不得暴露认证信息、真实数据或路径。本次不新增网页入口。
## 使用和边界

- Node MCP 沿用 `metersphere.functional.execution.prepare_data`。先用 `action=plan` 查询。仅对当前契约返回且仍有效的候选排序，保留 `estimatedSeconds` 和禁止执行标记。实测生效后看 `reuse.basis=LOCAL_FEEDBACK`、`adjustedSeconds` 和 `experience`，无需修改公共配置。
- 前端或数据库完成独立回查后，原样带回计划的项目、用例、计划、环境、数量、预留引用、经验键和可用路线，使用 `action=feedback`、`confirm=true`。嵌套字段 `feedback` 传 `route`（UI 或 DATABASE）、候选的 `id` 和 `version`、`elapsedMs`（1 至 86400000）、`outcome`（CONFIRMED 或 FAILED）和独立证据的 SHA-256 小写十六进制 `evidenceHash`。没有明确结果时不提交。摘要仅用于去重，无法证明证据真实性。标注为人工报告，不能用于审批。
- 批量路线只采集已有审批 `recipeBinding`、本地写入标记、契约、库存和回查一致的 COMPLETE 或 FAILED。耗时从写入标记至首次有效终态回查，含异步等待和人工延迟，超过一天不计。断连、部分完成、状态不明不计为失败。只查原请求，不自动重发。成功仅表示数量核对相符，仍须核验业务状态。
- 沿用 `MS_DATA_PREP_ROOT`，未设置时使用当前用户主目录。子目录 `.msp-preparation-v1` 仅存范围摘要、事件摘要、时间、时长、来源与结果。按 MSP 服务地址、用户、项目、环境、经验键、方法、版本、路线和缺口量隔离。保留最近 512 条，30 天后不再使用，下次写入淘汰。去重在保留窗口内生效。不同用户的文件系统隔离依靠主机账户权限，不具备防本机文件所有者篡改的能力。
- 每个范围使用最近 20 条，至少两条才调整。成功时长中位数限制在原估算的四分之一至四倍。自动批量与人工反馈分别保留相当于 2、6 条原估算的权重。失败只增加预计成本。并发写入互斥，异常中断遗留 `writer.lock` 会使记录不可用，排查时先确认无活动写入。读取损坏时保留原估算，报告安全错误分类，不自动覆盖损坏记录。

## 验证范围

在 `metersphere-mcp` 中执行 `npm.cmd run build` 和 `node --test --test-concurrency=1 test/prepareData.test.mjs test/preparationRecipe.test.mjs test/preparationFeedback.test.mjs`。测试使用本机临时 HTTP 业务服务与契约替身。真实 MSP、业务数据和部署验收不在该定向测试覆盖范围；镜像构建按用户要求不执行。
2026-12-16 本地编译通过，三组定向用例共 15 项通过，0 项失败。损坏文件注入触发预期的 PREPARATION_FEEDBACK_UNAVAILABLE，日志只保留时间、阶段、稳定分类。

后续本机真实 MSP 复测及样例范围见 [执行复核与回归记录](intent-review-20261216.md)。使用最终 Node 构建复核了导航序号、目标变化和准备反馈去重，仍未接入生产业务。
