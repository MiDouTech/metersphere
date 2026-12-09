# AI 测试执行优化实施与验证记录

日期：2026-12-09。方案基线见同目录 `design.md`。初始代码基线 `4416d13228959ec73a8dec80f01343901ad28220`；发布前已同步上游 `c2aab0df4f`（51个提交），本次迁移改为174，最新合并复验见 `github-delivery.md` 与 `publish-verification.json`，工作分支 `codex/ai-test-optimization-current-20261209`。本文描述已写入的实现及实际证据，不表示已经部署或通过线上验收。

## 需求追踪

| 需求 | 前端入口与实现 | 后端与数据 | 验证证据 |
|---|---|---|---|
| 无稳定本地环境仍可复用脚本 | 执行中心 `/execution/reuse-packages`；候选上传、版本清单、下载、发布、停用、回滚、新增版本 | execution-packages REST；不可变版本与 ZIP、manifest、SHA256、上传分块及请求收据；迁移174 | 包服务5、HTTP3、MySQL1测试；Python4测试 |
| 按测试目的执行，降低不必要阻塞 | facts 展示 intent、断言与原步骤映射 | functional-executions/v2；冻结源用例/策略哈希；复用真实结果事务；保留 BLOCKED/PENDING/SKIP | 合同4、原执行8、真实MySQL执行1；Node schema/转发 |
| 防止总结上下文后重复动作 | runs 页进度组件，显示断点、待核对副作用和修订历史 | execution-progress；CAS、事件、任务租约/外部ownerKey；所有未确认副作用必须核对 | 进度1、HTTP、MCP协议回归和独立行为探针 |
| 重复动作跳过模型推理 | ZIP入口执行本地确定性脚本；失败后限额局部恢复 | portable_reuse.py 下载/校验/恢复/执行；包版本按环境、角色、引擎和用例哈希匹配 | Python4；模型不接收文件Base64正文 |
| 页面、REST、原生及Node MCP权限一致 | READ/RUN/PUBLISH 控制与安全错误提示 | 当前关联用户项目角色；Token项目白名单及资源校验继续生效 | 权限资源审计82精确+61兼容绑定、0未绑定；MCP权限回归 |
| 两个现有技能实际采用规则 | visual-ui-testing、miduo-wechat-testing 主入口更新 | msp-business-asset-management共享规则与便携脚本；metersphere-agent路由说明 | 四技能格式校验；HiFox八个去重技能ID同步回读，三个Agent绑定保留 |

“90%准确率、90%执行率”在实现中转化为执行路径可调整、关键断言必须保留、疑似结果可待核对；不能用降低判定标准制造通过率。目标比例不是已测得指标。

## 文件与前后端链路

仓库代码变更路径及 SHA256 见 `source-manifest.json`；四个外部技能正文与共享文件见 `skill-source-manifest.json`。主要文件：

- `frontend/src/views/execution/reuse-packages.vue`、`api/modules/execution-reuse.ts`、execution路由：真实表单与API、分块上传、稳定请求ID、项目切换清理、loading/empty/权限/异常状态。
- `frontend/src/components/business/ms-execution-progress/index.vue`、`ms-execution-facts/index.vue`、`views/execution/runs.vue`：断点和事实可见。
- `frontend/src/views/agent/page-object.vue`、`business-flow.vue`：执行包入口；包manifest可固定引用现有资产版本，不复制一套定位器库。
- `AgentExecutionPackageController/Service`、`AgentExecutionProgressController/Service`、`AgentIntentExecutionController`、`AgentExecutionReuseAccess/Contract`：真实服务实现。
- `AgentDirectExecutionService`、`FunctionalCaseService`：v2与既有执行结果、计划回写事务贯通。
- `AgentExecutionPackageTools`、`AgentExecutionProgressTools`、`AgentDirectExecutionTools`、`metersphere-mcp/src/tools/executionPackages.ts`及index：21个新工具贯通原生与Node入口。
- `PermissionConstants`、bug-management `permission.json`及四语言资源、`AgentRuntimeRoleAccess`：发布权限注册和项目角色检查。
- `AgentMcpStreamableService`：新持久化资源绕过通用结果缓存，每次重新验证租约/归属并使用专用请求收据；避免旧缓存重放ownerKey或跳过状态校验。
- `AgentSensitiveDataSanitizer`、`BusinessAssetSafety`、`BusinessGovernanceExceptionHandler`：能力密钥脱敏、安全JSON错误和traceId。
- `V3.7.2_174__execution_reuse_packages.sql`：package、version、receipt、upload、chunk、progress、progress_owner、progress_event八张表。
- `scripts/ai-test-reuse/portable_reuse.py`及测试：不依赖持久化本地缓存的恢复运行器。
- `frontend/e2e/execution-reuse.spec.ts`：真实部署冒烟用例，未拦截接口、未伪造登录。

## 实际REST与MCP对应

REST统一使用 `/api/ai` 前缀（亦兼容 `/ai`）。参数模型以Controller和两端工具schema为准。

| REST | MCP能力 | 权限 |
|---|---|---|
| GET execution-packages、versions/{versionId}、{packageId}/versions、版本content、上传状态、请求收据 | execution_package查询/版本/下载/状态查询 | AI_EXECUTION:READ |
| POST execution-packages/candidates、uploads、uploads/chunks、uploads/complete、uploads/cancel | execution_package候选与文件传输 | AI_EXECUTION:RUN |
| POST execution-packages/publish、status、rollback | execution_package.publish/status_update/rollback | AI_EXECUTION:PUBLISH |
| GET execution-progress/{sourceType}/{sourceId}及events | execution_progress读取/事件 | AI_EXECUTION:READ |
| PUT execution-progress；POST claim/release | execution_progress保存/占有/释放 | AI_EXECUTION:RUN，另校验真实来源/任务租约/ownerKey |
| GET functional-executions/v2/contract；POST functional-executions/v2 | metersphere.functional.execution.contract_v2/submit_v2 | 复用既有用例读取/执行及来源授权 |

新增PUBLISH是用户角色权限，不是新增Token Scope。现有Token不用逐项加Scope；它也不能越过关联用户权限。部署后需在既有角色配置中给负责发布的人赋予发布权限，普通执行者仍可保存候选。服务端逐次校验项目归属，前端隐藏按钮不能替代后端校验。

## 复用、发布和恢复的具体行为

采用完整ZIP + 结构化manifest + 不可变版本 + 核心摘要。ZIP保存可执行入口及依赖说明；manifest保存引擎/版本、环境引用、角色、用例哈希和可选固定资产版本。密码、Token、ownerKey及真实私密配置不进入包。运行时从授权环境注入。恢复器只在本地处理文件内容，模型只得到ID/hash/路径/摘要。

大小限制：压缩包10MiB、分块64KiB、解压总量50MiB、单文件10MiB；拒绝越界路径、符号链接、重复条目、加密文件和命中敏感内容的代码。上传暂存按分块保存，过期数据限量清理。下载校验hash后原子恢复。兼容性不满足时不直接重放。

候选不会自动成为正式版本。发布需真实成功的外部执行会话、与版本/hash/引擎/环境/角色一致的验证记录、已接受的v2结果、关键断言覆盖及证据，并且没有未确认副作用；CAS防止覆盖并发修改。回滚只切换到已有发布版本，历史不可变。

执行前持久化intent及关键断言；指导步骤允许等价路径，不能绕开权限/金额/环境等测试目的。v2提交保留原用例哈希和多对多步骤映射，旧接口兼容。证据不足返回待核对或阻塞，不伪造成功。

每个有副作用的动作先记录PREPARED和operationKey，再执行并确认。PREPARED、DISPATCHED、UNKNOWN等所有未CONFIRMED状态恢复时先查业务状态。仅确认未发生后才重试；不可因上下文压缩直接重跑。外部ownerKey私有、只存hash、TTL120秒；TASK继续服从既有租约。CAS版本冲突需重新读取，不能盲写覆盖。

这实现的是“先推理形成可复用确定性动作，再复用脚本”的机制，没有引入Stagehand/Browserbase服务依赖。PC微信/Python及Android Accessibility入口纳入manifest；真实设备兼容性仍需实测。进程退出码不自动等于业务测试通过。

## 实际验证

发布前同步上游后的结果以 `publish-verification.json` 和publish日志为准。`verification.json`与下文原始48/72/4结果保留为上次开发交付的历史证据，不冒充同步上游后的新结果。

后端（JDK21、已安装Maven，离线依赖）：

```powershell
& 'C:/SoftWare/JetBrains/IntelliJ IDEA 2026.1.3/plugins/maven/lib/maven3/bin/mvn.cmd' -o -pl backend/app -am '-DskipTests=false' '-Dquality.mysql=true' '-Dtest=AgentExecutionReuseContractTests,AgentExecutionPackageServiceTests,AgentExecutionProgressServiceTests,AgentExecutionReuseHttpTests,AgentExecutionReuseMySqlTests,AgentDirectExecutionTests,AgentDirectExecutionMySqlTests,AgentMcpStreamableServiceTests,AgentSensitiveDataSanitizerTests' '-Dsurefire.failIfNoSpecifiedTests=false' '-DskipAntRunForJenkins=true' package -q
```

结果：退出0；48项测试，0失败/错误/跳过；app-3.x.jar已生成。真实MySQL使用本工作树独立datadir和回环13326端口，未连接共享或生产库。验证了本次迁移，不代表真实存量克隆库升级对账。

```powershell
npm.cmd --prefix metersphere-mcp test
python -m unittest discover -s scripts/ai-test-reuse -p test_portable_reuse.py
pnpm.cmd -C frontend run test:permission-resources
pnpm.cmd -C frontend run test:api-contracts
pnpm.cmd -C frontend exec playwright test e2e/execution-reuse.spec.ts --list
git diff HEAD --check
```

结果：Node72通过；Python4通过；权限与API静态合同检查通过；E2E发现2条用例，仅发现不算运行；差异空白检查通过。独立协议行为探针从6个RED回归至0，覆盖未确认副作用、通用缓存绕过和能力密钥脱敏。

前端最终检查：

```powershell
pnpm.cmd -C frontend exec vue-tsc --noEmit --skipLibCheck
pnpm.cmd -C frontend exec eslint src/api/modules/execution-reuse.ts src/views/execution/reuse-packages.vue src/components/business/ms-execution-progress/index.vue src/components/business/ms-execution-facts/index.vue src/views/execution/runs.vue src/views/agent/page-object.vue src/views/agent/business-flow.vue src/router/routes/modules/execution.ts e2e/execution-reuse.spec.ts
pnpm.cmd -C frontend exec vite build --config ./config/vite.config.prod.ts
```

均退出0。生产构建重新基于冻结源码执行，核对产物确有新增版本、版本分页与清单功能，证据见frontend-artifact-proof.json；较早成功但缺少最后改动的产物已被取代。完整应用打包结果及JAR内容核对见verification.json与application-artifact-proof.json。最终资源打包复用已经编译并通过48项测试的后端class，命令为 `mvn -o -pl backend/app -am -Dmaven.main.skip=true -Dmaven.test.skip=true package -q`；这是资源打包，不冒充再次执行测试。

Modern Web Guidance：修改前检索并阅读表单/文件上传指导，采用真实label/文件输入、请求状态与错误反馈；未引入远端页面模板或新增前端框架。

## 技能与HiFox

四个实际技能均有源文件改动，主入口不依赖另装缓存技能。共享reference给出包、断点、intent、旧能力降级及副作用恢复规则。HiFox三Agent按实际绑定去重后共八个技能ID已同步回读；额外远端文件与其他绑定保留；常驻指令仍要求读取当前绑定最新版。证据为hifox-sync-result.json和最终readback记录；快照位于skills-before/skills-after。

## 尚待外部环境验证及风险

1. 当前没有本次分支的已部署服务和授权测试登录态；真实浏览器端到端、在线MCP完整链、PC微信及Android真机回归尚未执行。仓库约定正式验收在用户明确通知已部署后进行。
2. Docker CLI不可用，未执行镜像构建、容器启动及健康检查。没有声称通过；未启动或修改Kafka/CDS。不能把本地MySQL测试等同于容器或应用健康验证。
3. 尚未取得同一组用例的优化前后耗时、执行率、准确率基线；无法承诺具体倍速或90%指标。上线后应按相同用例、环境、角色记录耗时、模型调用数、重复动作、阻塞分类、误判并人工抽样复核。
4. 未运行全仓所有测试；本次是相关模块完整反应堆构建及指定回归集合。依赖已有Browserslist/eval警告未在本任务扩改。
5. GitHub提交、合并和上游PR单独记录于github-delivery.md；未部署。原始有其他改动的checkout未覆盖。本次已核对上游迁移172并改用174。

部署后的真实冒烟命令（使用有对应角色的真实测试账号导出的storageState，勿把登录文件入库）：

```powershell
$env:PW_BASE_URL = 'https://你的已部署测试站点'
$env:PW_STORAGE_STATE = 'C:/secure/msp-test-login.json'
$env:MSP_E2E_PROJECT_ID = '实际已授权项目ID'
pnpm.cmd -C frontend exec playwright test e2e/execution-reuse.spec.ts
# 上传冒烟额外设置；使用经检查无秘密的真实ZIP与manifest，测试保留候选数据。
$env:MSP_E2E_ALLOW_WRITES = '1'
$env:MSP_E2E_PACKAGE_ZIP = 'C:/test-data/execution-package.zip'
$env:MSP_E2E_PACKAGE_MANIFEST = 'C:/test-data/manifest.json'
pnpm.cmd -C frontend exec playwright test e2e/execution-reuse.spec.ts
```

具备Docker后的镜像构建可执行以下命令（只构建，不擅自拉起仓库中含Kafka的整套compose）：

```powershell
$unpack = 'backend/app/target/reuse-verified-dependency'
New-Item -ItemType Directory -Path $unpack -ErrorAction Stop
Push-Location $unpack
jar -xf ../app-3.x.jar
Pop-Location
docker build -f Dockerfile.backend --build-arg DEPENDENCY=backend/app/target/reuse-verified-dependency -t msp-reuse:verify .
```

若使用仓库已有隔离Compose，须先由环境负责人确认其依赖已运行并配置QUALITY_DB_PASSWORD/QUALITY_STORAGE_PASSWORD；只启动app、不拉起或修改Kafka/CDS：

```powershell
New-Item -ItemType Directory -Force .verification | Out-Null
@'
services:
  app:
    image: msp-reuse:verify
'@ | Set-Content .verification/reuse-image.compose.yml
docker compose -p msp-quality-verify -f deploy/quality-verify.compose.yml -f .verification/reuse-image.compose.yml config --quiet
docker compose -p msp-quality-verify -f deploy/quality-verify.compose.yml -f .verification/reuse-image.compose.yml up -d --no-deps app
Invoke-RestMethod 'http://127.0.0.1:17071/actuator/health/readiness'
docker compose -p msp-quality-verify -f deploy/quality-verify.compose.yml -f .verification/reuse-image.compose.yml ps app
```

上述命令未执行；readiness必须为UP，仍不能替代授权UI/MCP流程。真实站点应采用其已有部署方式和实际管理端口，不可使用本地单元测试凭据作为真实环境配置。最小外部条件是部署本分支并提供授权测试项目/账号，以及需覆盖的微信设备。收到部署通知后执行真实角色矩阵、上传发布回滚、断网恢复、副作用对账和性能对照验收。
