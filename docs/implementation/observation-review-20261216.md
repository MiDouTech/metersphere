# 重复观察纠偏 · 开发追踪草稿

|需求|入口|实现|后端|数据与配置|验证|
|---|---|---|---|---|---|
|交错会话保留各自观察、避免过期响应污染|Node MCP execution_flow.activity_append|executionHints.ts|ExecutionActivityService.append 原有授权、序列及回执|单客户端至多 64 个短期流，只存摘要与序号|交错、乱序、重复回执、异常、过期|
|给出复核定位，避免误用动态值|同上|附加序号、当前批次事件位置、复核建议|不改变服务器记录、原始回执与契约|不持久化页面、目标、证据、业务值或步骤内容|步骤切换、无指纹、无进展、脱敏|

协议核对：Java 的 acceptedSequences、duplicateSequences、throughSequence 为原始结果字段。OFF 返回 observationSkipped。客户端 ActivitySummary 的 stepKey、informationFingerprint 为可选。任一缺失时没有足够依据识别同一位置，不跨步骤建议。对已接受的新序列才评估，连续事件在收到回执及宿主观察时间两方面均检查间隔。仅作 Node MCP 工具建议，直连原生服务的执行端仍需独立使用自己的观察策略。在 metersphere-mcp 下 npm.cmd run build 通过，node --test test/executionHints.test.mjs test/executionFlowHost.test.mjs test/executionFlowTools.test.mjs 21 项通过。使用合成事件和服务回执，未模拟真实页面变化或收集实际提速。eventIndexInBatch 从 0 开始，建议仅指向当前步骤，不保存 DOM、截图或业务状态。
