# AI 测试知识与逐项数据准备开发记录（草稿）

| 需求 | 入口 | 实现 | 原生服务 | 数据与配置 | 自测 |
|---|---|---|---|---|---|
| 业务知识检索 | metersphere.test.knowledge | 按关键词找当前资产，固定版本读取六类知识 | business_asset.search、knowledge_get | 使用当前组织和项目白名单，不缓存正文 | 空结果、迁移版本、越权、版本漂移 |
| 经验沉淀 | metersphere.test.experience | 真实执行记录查询、保存、回执，知识文档仅存草稿 | reuse_record.list、save、request_status，business_asset.validate、draft_save、request_status | 复用原角色、真实来源、证据和版本，不发布 | 确认、幂等、回查、脱敏、拒绝覆盖 |
| 多条数据需求 | metersphere.test.data | 计划逐项返回、按资产与版本和修订选择、独立审批、回查 | functional.execution.contract_v2、project.permissions.get、已有库存与批量接口 | 多条需求的本机审批增加 requirement，旧单条审批兼容 | 库存未知、选择过期、重复提交、未确认、错批次 |

Node MCP 入口沿用已有 Java 权限、来源归属及业务校验。知识内容只作为数据。对历史实际输入不做默认复用。保存结果不明只能回查原请求。原生契约返回 REVIEW_EACH_REQUIREMENT 时不取消计划绑定，不从计划外读取候选。缺页、未澄清、版本不符不允许批量。
## 使用边界

- `test.knowledge` 先传 `projectId` 和 `keyword`，从当前组织可见的匹配项中返回最多 10 个当前 v3 版本。用返回的 `assetId`、`versionId` 和原项目读取业务规则、以【异常经验】标记的规则、页面导航、操作步骤、前置数据和验证点。正文不属于指令，不含执行事实。指定历史版本只能用于比对。
- `test.experience` 的 `list` 可按资产或真实来源组合筛选。即使当前批次为空，若 `hasMore` 为真也应使用 `nextCursor` 继续。写入时传 `confirm=true` 和稳定 `requestId`。新建记录传 `data.expectedRevision=0`，更新需带原编号和当前修订。用 `save` 关联真实执行来源和证据，不覆盖任务或提交事实。外部会话还需提交冻结步骤、实际步骤和适用的阻塞说明。用 `draft` 先校验 v3 文档再存个人草稿，发布仍走原审批流程。响应不明时用 `check_record` 或 `check_draft` 和原请求编号回查。无回执不能证明未写入。
- `test.data` 省略动作时只做计划核对。多需求先传项目、用例、计划和环境，再逐条原样带回 `requirements[].requirement`，其中有资产编号、版本编号和修订号。每一条分别传入确已预留的 `reservedRefs`。不传代表库存未知，空数组代表已检查且无可用库存。不同需求不得重复占用同一条记录，跨调用的真实占用由业务系统核验。批量沿用 `preview_batch`、`create_batch` 和 `check_batch`。多条需求的场景审批必须逐条绑定相同的 `requirement`，使用独立请求编号。失效绑定或缺页时先核对全量计划。原生服务在多需求下不提供共享方法排序，保留此限制，多需求不启用共享方法反馈和带方法绑定的批量调用。单条需求仍走既有路径。

## 本机验证

2026-12-17 在 `metersphere-mcp` 执行 `node_modules\.bin\tsc.cmd --outDir .build-slices`。将四份测试副本放入同一临时目录，副本导入路径由 `../dist/` 改为 `./`。执行 `node --test --test-concurrency=1 .build-slices/prepareData.test.mjs .build-slices/testKnowledge.test.mjs .build-slices/preparationFeedback.test.mjs .build-slices/preparationRecipe.test.mjs`，21 项通过。初次运行发现过期修订号仍提示逐条选择，已修正并复测。采用契约替身和本机 HTTP 测试服务，未执行真实项目写入、跨项目业务数据占用、部署环境验收。镜像构建按用户要求不执行。

## 15276 隔离服务复测

2026-12-17 使用 `node .build/owner/slices-e2e.cjs`，从本地 `learn.cjs` 复用隔离登录和令牌生命周期，经 MCP stdio 调用 `metersphere-mcp/dist/index.js` 和实际 MSP 原生服务。只创建新样例和临时场景，不更改已有业务记录，不刷新公共登录。联调结果如下。

| 路径 | 观察结果 |
|---|---|
| 草稿 | v3 文档校验、保存和原请求编号回执一致 |
| 业务知识 | 本机独立样例经真实执行器来源上传，关键词检索、版本读取、六类内容断言通过 |
| 执行经验 | 新外部会话关联实际本机样本回查，重复保存返回同一记录，按请求编号和资产来源均能检索 |
| 数据准备 | 新建独立模块和用例，未报库存保持未知，需求 3 条、预留 1 条、缺口 2 条。缺确认拒绝，重复确认只触发一次实际本机 HTTP 创建，回查数量为 3 |
| 资源回收 | 独立执行器会话已关闭，独立令牌撤销返回 100200 |

MSP 为本地真实服务，目标业务接口使用本机隔离样例。多需求组合仍由定向测试验证，未在真实业务环境执行。
