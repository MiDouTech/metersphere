# 按批准需求进行的第二轮自测报告（草稿）

日期：2026-12-07。需求基准为正式批准《测试 Agent 执行留痕与业务知识闭环实现方案》v1.0，文档 ID 069beb5c-3024-4587-a95f-78974bf49cf1，SHA256 D7481E233C31AE001045137EA8AD0C8D77A3370FAFFBDB2B80879A3163D0E1DD。用户本轮明确要求以需求为准重新自测，不围绕实现设计测试。

同时复核已批准产品基线《MSP 业务资产重建与受控执行清理产品文档》v1.0（2026-11-19）的平台职责、业务理解持续更新、固定版本、配置安全及独立执行器条款。本报告范围是本次批准的执行闭环，不将其他既有产品功能冒称本轮全部重新验收；资料与检查点留痕不恢复旧冻结动作/租约前置依赖。

先固定 requirements-retest-plan.md 的 27 组业务场景及预期，再选用接口、数据库、故障注入、浏览器和技能推演验证。原测试只作回归，不代替本轮需求验收。所有业务输入均为隔离合成数据；没有向生产提交测试结果或补造历史资产。

## 本轮发现与修复

| 编号 | 从需求观察到的缺陷 | 修复及红绿证据 |
| --- | --- | --- |
| D01 | 名称字符串、null、空对象或没有版本的资料仍被接受，无法追溯资料基准 | 每项要求 id 和 version/hash，可选 title，拒绝未知结构；requirements-red-contract.log 对应四项失败，需求套件回归 |
| D02 | 重新测试没有前次运行关联，页面也无法回读前次身份 | START 可带真实同项目同身份 previousSessionId；幂等冲突不能改写原关联，GET/来源/归档保留引用，详情可打开前次运行；R27、browser-red-previous-reference.json → browser-green-details.json |
| D03 | 知识候选可缺少原版本和适用环境 | 要求 environment、差异、依据，baseline 为可读固定资产版本或显式首次知识；失败留存候选及历史回执；requirements-candidate-red.log → R20/R21 |
| D04 | HTTP 查询参数类型错误被当作 500 | 按统一安全协议返回 400、VALIDATION_ERROR、traceId；requirements-red-contract.log → R25 |
| D05 | HTTP 接受小数分页数量并截断，与原生 MCP 不一致 | 分页及时间参数严格校验整数和边界；requirements-red-contract.log → R25；Node 契约回归 |
| D06 | 页面没有需求约定的时间筛选入口 | 增加带明确标签的起止时间、范围校验；browser-red-time-filter.json → browser-green-filters.json |
| D07 | 多提交关联落库后，运行回读不提供关联列表 | GET 提供 submissionIds，详情提供逐来源读取入口，内容仍由实际 SUBMISSION 权限校验；requirements-readback-red-json.log → R14 |
| D08 | JDBC 别名大小写泄漏到 JSON，回执编号/时间在浏览器缺失 | 使用既有规范化转换；HTTP JSON 字段断言与浏览器时间展示验证；requirements-readback-red-json.log → R12、browser-green-details.json |
| D09 | 新事件没有可追溯序号，同毫秒事件依赖随机 ID 排序 | 真实会话锁内分配递增 eventSequence，幂等重试不新增；历史序号保持 null，不补造；按序号读取/归档；requirements-event-sequence-red.log → R07、迁移兼容测试 |
| D10 | 点击历史 TASK 轮次会跳到任务的当前轮次 | 详情按所选 executionId 调 SOURCE；任务管理是独立入口；browser-red-task-attempt.json → browser-green-details.json，断言旧事实存在且不出现新事实 |
| D11 | MySQL RR 下先建立快照再等锁，合法并发登记/事件/结束发生唯一键冲突 | 关键幂等、状态、序号与回读改为锁保护的当前读；前次不可变来源校验不在项目锁前锁原会话；requirements-concurrency-red-confirmed.log 四项实际失败 → 四项真实 MySQL 并发回归 |
| D12 | 只有业务资产读取权限的用户默认进入无来源权限的运行页 | 默认改进独立事实页；运行入口仅对实际运行来源读权限可见；角色导航行为 4 项，requirements-route-red.log → requirements-route-green.log |
| S01 | 技能没明确发布或回读失败时的 FAILED 操作及候选保留 | 补充当前 revision、稳定请求键、安全原因、候选基线/差异/依据/环境与真实回执保留；重试前查发布回执；独立技能推演复核关闭缺口，并同步露琪亚实际绑定的公共引用后回读一致 |

扩展权限回归还发现旧身份测试夹具停留在 V162 之前：缺组织表、组织级配置角色、来源 AI_EXECUTION:RUN 及现有源项目校验所需的组织业务元数据读取权限。只修正测试前置数据，未修改生产授权逻辑；增加来源撤权拒绝，组织配置撤权和关闭会话的既有拒绝断言仍保留。不能把该夹具修正算作生产缺陷修复。

## 需求追踪与实际证据层级

| 需求场景 | 自测覆盖与证据 | 限制 |
| --- | --- | --- |
| R01/R02 职责触发、咨询排除、项目未知、服务降级 | 对照批准原文的独立技能行为推演、实际 Agent 固定指令/技能回读，原 Agent 确认记录保留 | 规则层验证；新协议未部署，未让真实远端 Agent 执行该新接口 |
| R03/R04 幂等登记、同键冲突 | 真实 ExternalExecutorService、生命周期服务、事务；RR 旧快照并发登记 | 身份基础设施为夹具；另跑现行真实权限服务回归 |
| R05/R06 准备资料、范围、断连恢复 | 资料结构、不可变性、等待恢复；超时保留 UNKNOWN；浏览器显示断连而非结束 | 不模拟宿主后台常驻心跳能力 |
| R07 事件幂等、顺序 | 同键同正文、冲突正文、不同事件并发、同键并发、序号唯一及时钟回退注入 | 序号证明服务接收顺序，不证明外部未上报操作 |
| R08/R09 20 项混合结果与未执行范围 | H2/MySQL 18 PASS+2 FAIL、拒绝假 SUCCESS、缺项/重复/未知项/未执行无原因拒绝；浏览器 20 项回读 | 结果为声明事实，不冒称独立业务核验 |
| R10/R11/R12 取消、阻塞、等待、并发结束、响应丢失 | 准备中取消不捏造范围，阻塞保留未执行原因和支持步骤；并发结束唯一终态、稳定冲突；HTTP/原生 MCP 重试与回执 | 外部生产环境恢复仍待部署验收 |
| R13/R14 终态保护、多提交显式关联 | raw COMPLETE 不能绕过校验，结束后阶段/事件拒绝；两条真实归属提交关联、重复不增、跨项目/Token/草稿/伪造拒绝，关联列表回读 | 浏览器关联提交入口存在；本轮浏览器重点实测 TASK 历史及外部运行详情，未进行生产用例提交流程 |
| R15 权限 | 真实来源归属拒绝；Token 有效性/项目白名单、权限撤销、现行组织/来源权限套件 | 浏览器夹具固定测试身份，不代替生产登录/菜单鉴权 |
| R16 无资产事实 | 独立复用记录空 knowledgeRefs、真实自有检查点；运行列表不传 assetId；原事实与知识正文分离 | 无生产资产数据写入 |
| R17/R18 独立归档与刷新 | 真实队列 discover/drain、文件存储故障注入、失败预算、手动重试恢复；测试终态/时间/事件数不变；来源回读发现后来创建的归档指针 | 文件存储适配器注入失败/成功，不声称真实对象存储发布或部署后的浏览器归档重试已验收 |
| R19/R20/R21 按需知识与回读 | NO_CHANGE 不建资产，候选 baseline/environment、FAILED 候选保留及历史回执；伪造发布回执拒绝、版本回读失败不能 PUBLISHED；追加真实知识发布/读回套件 | 生命周期接口对知识外部依赖做故障注入；真实发布路径由既有知识服务测试另证 |
| R22 查询、分页、历史轮次 | 混合三来源、相同时间游标无重不漏、来源/状态/时间筛选；浏览器旧 TASK 不显示新轮次、空列表及筛选恢复 | UI 使用真实生产组件及真实服务/数据库，夹具替换登录、全局 Store 和 HTTP 适配；不是完整应用部署验收 |
| R23 错误显示 | 浏览器 403、500、离线和恢复；安全提示与 traceId，不出现 SQL/异常类；过期异步响应保护 | 本轮浏览器一个 Chromium 环境，不外推所有浏览器 |
| R24 历史兼容与迁移 | 真实 MySQL 将旧事件表恢复为迁移前结构、保留旧记录再执行 V171；旧事件序号 null、无伪造生命周期；旧 INSERT 列形状仍成功 | 完整目标生产库迁移、容器启动未执行 |
| R25 HTTP/原生/Node 一致 | 实际 controller/native handler/事务库协同；Node schema/转发 70 项；数字、错误和 previousSessionId 契约 | Node 契约测试不冒充一次线上连接 |
| R26 安全诊断与事务 | 数据库故障导致状态/事件/回执原子回滚；归档真实失败路径记录关联 ID、阶段、SQLState 08006/错误码 9001，不泄露注入的原始消息 | 未接外部采集/告警，不声称已建立告警 |
| R27 重测与恢复 | 新任务新身份、真实前次引用、同键不能更改；恢复用原身份；浏览器前次链接实际回读 | 远端 Agent 新任务触发尚待部署后验证 |

## 实际命令与结果

最终命令、JUnit 汇总及逐场景运行身份分别见 requirements-validation-results.json、requirements-final-test-results.json、requirements-run-evidence.jsonl。浏览器步骤与断言在 browser-round-01…10.mjs，最终断言为 browser-green-details.json、browser-green-filters.json、browser-green-errors.json；真实 HTTP 路径及状态为 browser-http-evidence.json。

最新 24 个后端类报告合计 **239 项通过，0 失败、0 错误、0 跳过**，Node MCP **70 项通过**，前端角色导航 **4 项通过**。核心后端需求新增 64 项测试（含 H2/MySQL 两种数据库、RR 并发与迁移），逐场景记录 63 份运行观察，历史迁移会话另见 requirements-migration-run-evidence.json。统计来自各测试类最新有效报告，不是声称有一次 239 项的单独运行。

```powershell
# Maven 参数完整测试类列表保存在 requirements-validation-results.json。
./mvnw.cmd -pl backend/services/agent-integration '-Dtest=AgentRunConcurrentRequirementMySqlTests,AgentRunMigrationRequirementMySqlTests,AgentIdentityAuthorizationTests,AgentRunRequirementAcceptanceTests,AgentRunRequirementMySqlTests,AgentRunArchiveQueueRequirementsMySqlTests,AgentRunLifecycleTests,AgentRunLifecycleMySqlTests,AgentRunArchiveTests,AgentRunHttpTests,AgentRunArchiveToolsTests,ExternalExecutorServiceTests,BusinessReuseRecordServiceTests,AgentDirectExecutionTests,AgentMcpBundleServiceTests,AgentMcpStartupTests,AgentMcpStreamableServiceTests,AgentMcpToolContractTests,BusinessGovernanceExceptionHandlerTests,AgentTokenProjectAccessTests,AgentTokenFilterTests,GlobalAssetAccessTests' '-Drun.mysql=true' test -q
./mvnw.cmd -pl backend/app -am '-Dtest=AgentIdentityAuthorizationTests,BusinessKnowledgeServiceTests,BusinessKnowledgeDocumentTests' '-Dsurefire.failIfNoSpecifiedTests=false' package -q
./mvnw.cmd -pl backend/services/agent-integration '-Dtest=AgentIdentityAuthorizationTests' test -q
./mvnw.cmd -pl backend/app -am '-Dmaven.test.skip=true' package -q
pnpm.cmd --dir frontend run build
npm.cmd --prefix metersphere-mcp test
node frontend/scripts/test-execution-run-access.mjs
pnpm.cmd --dir frontend exec eslint src/views/execution/runs.vue src/views/execution/reuse-records.vue src/views/execution/components/BusinessReuseRecords.vue src/router/routes/modules/execution.ts
git diff --check
```

第一条因旧权限夹具失败 1 项，其余 213 项通过；第二条追加的真实知识服务 25 项通过，身份测试仍暴露已有元数据读取权限前置缺失，补齐夹具后第三条身份测试 5 项全部通过。最终打包单独跳过重复测试，不以跳过测试声称测试通过。最终汇总使用各类最新一次报告，不将中途失败日志写成通过。源码改动后取消的 requirements-frontend-build.log 不计通过；最终权限导航修复后的前端生产构建证据为 requirements-route-final-frontend.log，退出 0（包含 vue-tsc）；生产修改范围 ESLint 为 requirements-final-lint-clean.log，退出 0、无警告。浏览器一次 locator 语法错误、证据提取时扫描到旧临时库没有新增列，均为测试工具/历史夹具问题，已纠正并取得有效证据。

## 修改文件与前后端关系

最终应用打包退出 0，见 requirements-final-v9-app-bundle.log；实际 JAR SHA256 为 E53CBDAA62E263BC45D0D86E2BC3B5DFAC2530D414B792999E96A62D1528B96A。包内首页与最终前端 dist 的 SHA256 一致；V171 迁移及生命周期、外部执行器、Controller、原生工具四个 class 均与当前编译产物逐一匹配，见 requirements-final-bundle-verification.json。最终 V9 技术复审通过，48 文件哈希及可逆补丁检查通过；未冒充指定角色的正式审查。

最终 48 个文件及哈希以 review-manifest-v9.json、原始字节补丁 review-v9-raw.patch 为准。清单 SHA256 DB038D6E82651B19E8F24945F0FC2685A448A975E2D6EA3F7B24B1F4623C2FA5；补丁 SHA256 17D58838DBB7DF1FC4E49D3F91B94749DFE7E833F7131725B7D67678901FDCBA。`git apply --reverse --check` 验证补丁与工作区相符；此前 PowerShell 文本方式生成的补丁发生 CRLF 转换，不作为最终可应用补丁。生产变更仍在隔离分支 codex/test-agent-lifecycle-20261207，基线 69a6c26312f448d197d8f4ad34d4c816365d3e06，未覆盖主工作区改动。

- 前端 runs.vue → `/execution-runs` 列表/GET/SOURCE/RECEIPT；来源详情始终按所选 sourceType+id，不跳换历史 executionId；归档读取、重试仍走现有 `/ai/execution-archives`。
- AgentRunLifecycleController/Tools → AgentRunLifecycleService → 现有外部会话/事件、V171 生命周期/回执/提交关联；ExternalExecutorService 负责真实连接、鉴权、事件幂等及序号。
- BusinessReuseRecordService/Controller 与事实页面保留独立事实职责；AgentExecutionArchiveService 复用既有队列，不改变测试终态；BusinessKnowledgeService 仍单独负责发布及版本回读。
- Node 工具 schema/下载技能与共享 skill 同步字段及故障分支。skill 更新到露琪亚绑定的公共引用并回读一致，见 hifox-sync/reference-retest-verified.json；本轮没有重复唤醒或派发新线上测试。
- 新增需求、并发、迁移、归档队列测试及浏览器夹具；权限测试只更新夹具到当前规则，不放宽生产校验。

## 未执行项与剩余风险

Docker 镜像构建按用户要求不执行；主机无 Docker CLI，未进行容器启动/健康检查。未收到部署通知，未进行完整应用登录→真实 Agent→新服务→真实对象存储/知识发布→页面的正式验收；不能用本轮局部浏览器集成替代。CDS/Kafka 保持暂停，未部署、未提交、未合并或推送。

部署负责人按既有流程部署经指定审查通过版本后，在已有 quality 环境可执行 `docker compose -f deploy/quality-verify.compose.yml ps app` 与 `Invoke-RestMethod http://127.0.0.1:17071/actuator/health/readiness`，该地址不是生产地址。收到部署通知后按批准方案第 10 节逐一验证真实 Agent 触发、浏览器完整链路、对象存储/知识回执及目标数据库升级；不得为此擅自启动 Kafka/CDS。

指定正式审查仍须按仓库约定由左殇接收精确最终差异；此前向既定共享会话投递被 403 拒绝，未另建窗口或修改运行绑定。技术复审与正式审查、部署验收分开记录。测试支持本报告所列范围，不能证明代码绝对不存在其他缺陷。
