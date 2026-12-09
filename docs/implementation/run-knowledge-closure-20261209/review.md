# 独立审查与复核

审查方式：独立只读审查Agent `closure_code_review`，未参与实现，不修改文件。不是项目指定外部审查人左殇的身份或结论。基线main `4416d13228`，本任务未提交差异；精确差异及哈希由最终manifest记录。

## 发现及处理

|发现|修复|验证|
|---|---|---|
|过期领取重放可激活旧代次并消耗预算|领取写幂等回执，过期原代次拒绝，新代次独立领取|expiredClaimReplayCannotReactivateOldLeaseGenerationOrConsumeBudget，实际RED后修复|
|活动检查点可被新检查点替换、准备阶段可绕过恢复|有活动指针禁止替换和任何非WAITING阶段更新；RECOVER清指针并维护首次执行时间|activeCheckpointCannotBeReplacedOrBypassedThroughPreparation，实际RED后修复|
|TASK/SUBMISSION记录缺摘要|批量读取结果；TASK按步骤最高attempt归并；SUBMISSION按用例结果汇总|taskAndSubmissionRecordsIncludeActualResultSummaries，null摘要实际RED后修复|
|列表与详情共享请求代次造成加载不结束|列表独立listGeneration，详情不影响列表finally，卸载失效|浏览器1秒网络延迟同步触发刷新/详情，RED stuck=true→GREEN stuck=false|
|过期状态与重试错误不一致|次数耗尽优先报明确错误；过期任务状态投影明确|expiredFinalLeaseIsReportedAsFailedInsteadOfProcessingForever，H2/MySQL通过|
|待办先分页运行再过滤，稀疏扫描|真实任务EXISTS过滤置于SQL分页前|最终回归包含知识待办查询|

复核原文摘要：“此前报告的问题均已有对应修复，本轮静态检查未发现这些修复引入新的阻塞项”。后续对必要全套回归修复的增量复核：“未发现新的交付阻塞或测试弱化”。

## 全套回归暴露的基线问题

1. BusinessKnowledgeMcpToolsTests旧测试验证5参数list，HEAD工具实际上已调用7参数。本次扩展为10参数后，同步测试默认空筛选、实际筛选转发及超长游标拒绝，未改接口授权。
2. ProjectOriginalFileValidatorTests仍要求历史Scope额外拒绝，与用户2026-11-23明确RBAC约定冲突。修正断言并增加空历史Scope覆盖，未改变授权实现。
3. AgentCaseImportService把安全PlanReviewFailure包装为通用MSException，导致缺少确认的具体错误码丢失。增加安全业务异常分支，保留IMPORT_FOLLOWUP_REQUIRED及原HTTP语义，同时记录现有安全诊断；原确认门槛、权限和状态不改。原测试继续断言具体错误码及无写入。

以上三项已交同一独立审查者增量复核，结论无新阻塞。全套通过与否仅以实际最终日志/报告为准。

## 审查边界

静态审查不代替运行验证；审查者未运行大套测试、生产数据量查询计划或真实多角色部署集成。浏览器使用真实生命周期/记录controller/service/数据库，IAM和空知识库存为隔离fixture，不是生产验收。无Docker/Podman时容器启动与健康检查仍未执行，不能由浏览器或MySQL测试替代。
