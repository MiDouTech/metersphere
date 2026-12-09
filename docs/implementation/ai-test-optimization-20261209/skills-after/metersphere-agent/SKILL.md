---
name: metersphere-agent
description: Connect to MeterSphere through its remote MCP endpoint to search, create, update, or submit test cases, test execution results, test plans, reviews, and bugs. Use for MeterSphere platform queries or operations in test, production, or private deployments.
---

# MeterSphere Agent

Use this skill when the user asks you to search, create, update, or submit MeterSphere test cases, test execution results, test plans, reviews, or bugs through the MeterSphere remote MCP endpoint.

The skill never contains a real token. Only when no usable connection exists, ask the user to create a personal Agent Token in MeterSphere and configure the client with `Authorization: Bearer ${METERSPHERE_AGENT_TOKEN}` or `X-API-Key: ${METERSPHERE_AGENT_TOKEN}`.

Built-in platform addresses:

- Test: `https://msp.ebcone.net`
- Production: `https://msp.ebcone.cn`

Default MCP endpoints:

- Test: `https://msp.ebcone.net/api/mcp`
- Production: `https://msp.ebcone.cn/api/mcp`

Only ask the user for a base URL when they are using a non-standard private deployment.
Transport: Streamable HTTP

## 执行包与恢复协议

Web 与微信测试执行时读取共享[执行复用契约](../msp-business-asset-management/references/execution-reuse.md)。先发现当前环境 execution_package、execution_progress 和 functional.execution.contract_v2/submit_v2 的实际工具与 schema；本地实现或文档列名不证明线上可用。包索引、版本、分块上传下载、验证发布与进度分别处理；当前角色和项目权限逐次校验，不新增 Token Scope。旧服务缺能力时继续已有可执行业务，实际结果按旧协议可表达范围提交，其余事实独立保存并披露，不将阻塞强塞成功。

EXTERNAL_SESSION 恢复使用原 sourceId，先领取并续期私有 ownerKey，日常保存进度不释放租约；TASK 继续使用原任务 lease/checkpoint 协议。写请求超时沿用原 requestId 和原正文，先查回执；查询 UNKNOWN 不证明业务没有执行。凭据、ownerKey、leaseToken 不写知识或证据。包下载固定 versionId 并校验 hash；缓存结论不能当本次实际结果。

## 职责边界与资源调用

本技能负责MSP环境、连接、权限、分页、版本、幂等、资源归属及调用回读，不负责决定业务预期、执行浏览器或设备测试、提炼知识格式。知识语义和内容分流调用 [msp-business-asset-management](../msp-business-asset-management/SKILL.md)；确认缺陷及测试结论由执行技能决定。

用户指定站点优先，.net/.cn连接和ID不混用。组织级资源sourceProjectId为授权上下文，不是内容过滤条件；以当前工具契约为准。先复用可用连接，不重复索取令牌。所有权限继承关联用户当前角色，不猜新增Scope。

AI业务资产上传的source由同Token、环境和上下文executor.connect返回；evidenceRefs仅真实executor.evidence的evidenceId，不能放URL、路径或附件ID。证据归属/来源错误可能返回通用访问错误，先核对参数再归因权限。秘密不输出。写请求使用稳定幂等键，内容变化换键，超时先读状态，版本冲突读后合并，写后回读核验。

已知业务资产、配置、数据和证据能力不等于已具备独立复用记录能力。新能力必须发现和核实契约；不得调用文档方案中的拟议接口冒充现有接口。

## 业务知识与复用记录

知识内容、schema2参数、独立事实、迁移及复合步骤身份统一读取 [共享技能](../msp-business-asset-management/SKILL.md) 与其 [MCP契约](../msp-business-asset-management/references/mcp-contract.md)。本技能保留自身执行/连接职责，不复制内容规则；调用前发现目标环境能力，本地实现不代表线上部署。


## 测试任务生命周期（2026-12-07）

接受实际测试工作时（包括专职测试 Agent 根据固定职责自主进入测试），在准备阶段读取并执行[运行闭环契约](../msp-business-asset-management/references/execution-lifecycle.md)。纯咨询和用例设计不建立测试运行。事实记录不要求先有业务知识，知识仅在稳定变化时更新；分别回读运行终态、事实归档和知识版本。先发现目标环境能力，旧服务缺少新协议时明确记录待同步，不声称已部署。
