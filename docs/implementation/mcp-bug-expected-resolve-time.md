# MCP 缺陷预计解决时间：修复协议

## 需求追踪

|需求|实现与接口|数据/配置|验证|
|---|---|---|---|
|单条修改、清空、省略保持|原生 metersphere.bug.update → AgentBugUpdateRequest → AgentBugWriteService → BugService|复用 expected_resolve_time，无迁移|日期边界、Jackson/Fastjson 显式 null 测试|
|批量更新|metersphere.bug.batch_update → Streamable 专用分派 → GenericMcpWriteService.executeBugBatch|复用 agent_idempotency_record|原生分派、逐条结果、真实 MySQL 回滚及重放|
|权限与并发|逐条项目角色/白名单/归属检查；单条更新在现有事务中先锁 bug 行，再读取版本和合并字段|无新增 Scope|权限拒绝、重放后权限撤销；锁实现已检查，完整业务并发仍待部署验证|
|客户端一致|Node update_bug / batch_update_bugs → 原生 MCP，稳定 requestId|无需新增授权|Node 3 项针对性测试及 noEmit 类型检查|
|可核验与诊断|AgentBugDTO.expectedResolveTime + 详情映射；失败安全分类、traceId、阶段、时间、根因类型、SQLState/错误码|复用 AgentSafeDiagnostics|字段回读转换和故障注入|

## 契约

- 日期为 Unix 毫秒，范围 0..253402271999999；null 清空，省略保持。不会猜测秒级值并自动换算，调用方需明确单位。北京时间 2026-12-08 00:00 对应 1796659200000。
- 批量顶层 requestId 必填，updates 1..100 条，bugId 不可重复。每条可带 expectedUpdateTime；推荐先读版本。
- 批次请求键绑定完整原始参数；变更内容必须换键。同键重试跳过已成功项，重试失败项。成功项返回的是原操作结果，当前状态需 get 回读。
- 执行前检查全部目标授权；未获授权不执行批次。执行时每条再查权限，每条事务与幂等结果一起提交。
- 遇错停止，返回 items 的 SUCCEEDED / FAILED / NOT_EXECUTED；整体 SUCCEEDED 或 PARTIAL_OR_FAILED。调用方必须检查业务状态，不能只看 HTTP 成功。
- 网络结果未知时使用完全相同的批次键和参数重试。未加入新的监控或通知渠道。

## 自测与限制

运行命令：

```powershell
node --test metersphere-mcp/test/bugBatchUpdate.test.mjs
node metersphere-mcp/node_modules/typescript/bin/tsc --noEmit -p metersphere-mcp/tsconfig.json
python scripts/test-mcp-bug-batch-mysql.py
git diff --check
```

Java 定向测试只编译本次涉及的类和测试，复用本地 Maven 缓存依赖与现有 target/classes，不执行应用打包。MySQL 脚本在本机 13326 端口创建独立临时实例，退出时停止自己启动的进程，不连接测试/生产数据库。Windows 需要已安装 Java、MySQL 8 和已缓存依赖。

未执行应用构建、Docker 构建、容器启动或部署后的页面验收。完整业务保存副作用、页面时区显示及真实应用并发，需部署后再核验；本地 MySQL 测试验证的是批量协议与事务，不冒充部署验收。

本次结果：Node 3/3，Node noEmit 类型检查通过；Java 9/9（8 项单元/协议测试 + 1 项隔离 MySQL 集成测试），无跳过；git diff --check 通过。生产构建按用户要求不执行。Java 定向测试使用的依赖来自已有缓存，不代表完整应用构建通过。
