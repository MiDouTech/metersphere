# 测试结果批量回写与恢复 · 开发追踪草稿

|需求|入口|前端和宿主实现|后端|数据及配置|验收|
|---|---|---|---|---|---|
|批量回写|metersphere.test.result|Node MCP 按原始行号返回提交回执、待核查与失败清单，展示沿用原有用例和计划|functional.execution.submit_v2 → AgentDirectExecutionService.submitV2|沿用当前用户角色、用例版本、证据归属、请求幂等、关联会话与提交表|混合结果、重复请求、超时、证据与权限错误、异常回执|
|进度保存与查询|metersphere.test.progress|Node MCP 调用原生 GET、SAVE、EVENTS、RELEASE|execution_progress → AgentExecutionProgressService|沿用 revision、租约及 ownerKey|并发冲突、读取及释放参数隔离|
|恢复检查|metersphere.test.resume|读取当前状态，优先核实待确认动作|execution_progress.claim/get|任务仍需原有租约，外部会话按需领取所有权|待核查、副作用未知、领取失败、空状态、版本错误|

异常路径遵循原服务协议。未获得可信回执的提交不得认定成功，不能自动重发或替换请求键。恢复检查不执行页面操作，不回放任何业务写入。没有新增前端路由、服务端接口、DB 或授权配置。

## 宿主调用

1. 读取 contract_v2，冻结 contentHash、policyHash、原始步骤和对应 stepRefs。通过 functional.execution.evidence.upload 在同一用户、项目、令牌和用例下登记脱敏证据。executor.evidence 的会话截图不能替代用例证据。
2. 调用 metersphere.test.result。输入 projectId 与 1–20 个 results。每行采用 functional.execution.submit_v2 的字段，省略 projectId，保留独立 requestId，可按行关联 sessionId。批内同一用例或同一请求键有歧义时拒绝相应各行。各行按顺序独立提交，不提供整批事务。
3. 按从 1 开始的 row 核对。PUBLISHED 表示已经发布，实际结论见 result，可能为 SUCCESS、ERROR、BLOCKED、PENDING 或 SKIP。任何一行未确认发布时整个工具返回 isError，已发布行不会回滚。reviewRows 为参数无效或被服务端拒绝的行，只在核查原始版本、权限、证据和请求后处理。retrySameRequestRows 是回执未知的行，仅用原令牌和原请求内容重发该行，不能换键重试。原生 AgentOperationExecutor 会在同一令牌与方法下核对请求哈希并重放已提交回执。
4. metersphere.test.progress 接受 projectId、sourceType、sourceId，并以 action 选择 GET、EVENTS、SAVE 或 RELEASE。EVENTS 可传 afterRevision。SAVE 还要带 expectedRevision、requestId、state，TASK 使用现有 leaseId 和 leaseToken，EXTERNAL_SESSION 使用 ownerKey。版本冲突后先 GET，再根据实际动作合并，禁止覆盖未核对状态。
5. metersphere.test.resume 接受同一来源三字段。只读模式不领取所有权。EXTERNAL_SESSION 可额外传私下保存的随机 ownerKey 领取或续期，使用同一个 ownerKey 调用 progress RELEASE。读取失败时仍须用原 ownerKey 核对或释放占用。TASK 通过现有任务协议领取。空进度返回 NO_SAVED_PROGRESS，有待查操作优先返回 RECONCILE_SIDE_EFFECTS_FIRST，其他进度返回 RECHECK_ENVIRONMENT_AND_CURRENT_STEP。所有情况均需实查当前环境、业务状态和证据，不能由进度推断业务已执行或已通过。

## 开发验证

在 metersphere-mcp 运行 `node_modules/.bin/tsc.cmd --outDir .build-reuse`。将 test/testResults.test.mjs 复制到临时输出目录，导入前缀从 ../dist/tools/ 调整为 ./tools/ 后运行 `node --test .build-reuse/testResults.test.mjs`，10 项通过。正式构建后的复查命令为 `node --test test/testResults.test.mjs`。无额外监控外接。镜像构建按用户要求不执行。

在本机隔离服务 15276 运行 `node .build/owner/test-results.cjs`，退出码 0。该脚本只在本地忽略目录，依赖临时构建、隔离登录态与独立项目。新建模块、用例和执行会话，使用本机 Chrome 离线页面点击确认并采集脱敏截图。空进度领取后 SAVE 返回版本 1，同请求重放仍为 1。恢复提示先核对操作，实查页面后保存为版本 2，GET 返回 2，EVENTS 仅两条，RELEASE 成功。上传用例证据后同批无效行返回 INVALID，有效行返回 PUBLISHED 和 SUCCESS。使用原请求重发有效行得到相同 submissionId，functional.execution.get 核实实际发布状态和相同证据 ID。会话 FINISH 返回 TERMINAL 版本 3，临时令牌撤销返回 100200。联调覆盖 Node 工具处理器和真实本地服务，未验证正式业务环境或外部 AI 宿主。
