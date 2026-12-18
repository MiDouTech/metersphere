# 页面入口复核 · 开发追踪草稿

|需求|入口|前端与宿主|后端|数据|测试|
|---|---|---|---|---|---|
|跨步骤查找已核对入口|Node MCP execution_flow.activity_append|执行工具回执增加入口序号建议|ExecutionActivityService.append 保留原有角色、会话、用例和引用校验|仅在本机按客户端、项目、会话、用例保留一条入口摘要，最多 30 秒|跨步骤、变化、过期、跨会话、重放|
|偏离时纠正|同上|当前目标与实测结构不符提示暂停并重查|原生服务没有目标判定能力，须由宿主按真实观察提供指纹|不存 DOM、URL、凭证、页面文本、业务值或证据|不同目标、引用缺失、偏离、无进展、失败、乱序|

宿主按 ActivitySummary 提交，增加可选 pageCheck，三个字段 entryHash、targetHash、observedHash 均为 64 位小写 SHA256。入口摘要需绑定环境、页面、角色、版本和入口操作。目标及实测分别来自预期与真实页面结构，排除动态值。仅 NAVIGATE + NEW_INFORMATION + 同会话 resultRefs、目标实测相等才记录候选。另一 stepKey 的 OBSERVE 或 READ_CONTEXT 须核对相同入口与目标并提供新的观察引用。旧宿主缺少指纹不产生跨步建议。

服务端只校验引用归属，允许 DEVIATION、FAILED 和截图引用。入口匹配由宿主声明，不能当作服务端确认成功。只建议回看指定导航，不复用断言、数据或证据。原生直连、浏览器和页面值均不自动改变。
## 2026-12-16 开发验证

- 在 metersphere-mcp 运行 `npm.cmd run build`、`node --test test/pageMemory.test.mjs test/executionHints.test.mjs test/executionFlowHost.test.mjs test/executionFlowTools.test.mjs`，构建成功，27 项通过。协议测试修复前抓到 pageCheck 透传。后续补测抓到重复引用及无导航时连续读的回归，修复后复测通过。单条导航最多保留 50 个引用摘要，引用重复或超限会使跨步建议失效。
- 本机隔离服务 15276 配合本地 Chrome 离线样例。开发脚本 `node .build/owner/page-review.cjs` 仅在本机忽略目录，需独立项目与登录态。通过 executor.run 新建任务、固定范围、保存两步计划，三次真实上传脱敏截图并追加活动。第 1 条回执无建议，第 2 条 REVIEW_PRIOR_NAVIGATION_ONLY 指向第 1 条，第 3 条 PAUSE_AND_RECHECK_PAGE_TARGET。任务以 CANCELED 结束，临时令牌撤销返回 100200。此轮发生在补充上述两个边界修复前。
- 测试仅覆盖宿主主动上报结构的协议链路和本地样例，未证明真实业务用例正确率或节省比例。未新增数据库、前端、配置或权限。按用户约定不执行容器镜像构建。
后续本机真实 MSP 复测及样例范围见 [执行复核与回归记录](intent-review-20261216.md)。使用最终 Node 构建复核了导航序号、目标变化和准备反馈去重，仍未接入生产业务。
