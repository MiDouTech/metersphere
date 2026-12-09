# AI 测试执行优化与 MSP 平台改造方案

日期：2026-12-09（北京时间）  
状态：技术评审稿 v1.0；本次仅交付方案，未实施技能或平台改造。  
执行入口：visual-ui-testing、miduo-wechat-testing。  
源码参照：C:/SoftWare/JetBrains/metersphere；本次只读检查，不代表线上部署状态。

## 1. 决策结论

MSP 需要增量改造，但不应重建已有执行、文件和知识系统。已有页面对象、业务流程、文件分块传输、执行事件、个人任务检查点、外部执行器生命周期及独立事实记录能力。缺口主要是可移植执行包治理、目的驱动执行映射、外部会话恢复及统一页面呈现。

仅改提示词可以先降低重复确认和机械遵循步骤；无法独立解决无固定本地环境的长期复用与跨会话恢复。完整方案需要技能、运行适配器、平台页面、服务、权限及 MCP 同步实施。

本稿给出拟议函数、REST、MCP 与权限的对应设计；未声称已完成实现或线上验收。拟议路径、类、表和权限键明确标识，编码前须核对实际仓库规范和现有迁移，避免重建等价能力。

## 2. 现状证据与限制

### 2.1 本次实际核对

| 证据 | 已观察事实 | 对设计的影响 |
| --- | --- | --- |
| 当前 MCP 工具 schema | page_object.get、business_flow.get 已暴露 | 复用页面语义定位及业务流程，不另存一套无关联定位文本 |
| project_file.upload.prepare schema | 原文件上传限定 xls/xlsx/xmind；支持 hash、不可变版本、分块和重试 | 不能直接声称支持 zip/脚本；复用传输基础设施，新增执行包用途及类型校验 |
| execution.events.batch schema | 需要 leaseId/leaseToken，有序幂等批事件 | 适用于 PERSONAL_MCP，不直接套用外部 session |
| execution.checkpoint.create schema | 保存快照并释放活动租约 | 不能每次写进度都调用，否则反复失去执行权 |
| execution.checkpoint.resume schema | 一次性 resumeToken、fresh preflightId | 恢复令牌不进入公共知识、普通事件或报告 |
| executor.run schema | START/GET/UPDATE/FINISH/RECEIPT 等，带 revision | 外部 Agent 继续使用原 session，不重复创建任务 |
| functional.execution.contract/submit schema | 不比较实际与预期文本；要求覆盖原步骤位置；结果仅 SUCCESS/ERROR | 当前严谨问题不能直接归咎平台文本匹配；目的驱动映射及阻塞状态需要兼容扩展 |
| AgentPageObjectController.java | /api/ai/page-objects；READ 读取、RUN 创建更新 | 保持既有权限语义，发布治理单独设计 |
| AgentExecutionCheckpointController.java | /api/ai/execution/tasks/{taskId}/checkpoints/{id}/resume；RUN | 个人任务恢复沿用已有路径 |
| AgentRuntimeRoleAccess.java | 根据工具映射 AI_EXECUTION:READ/RUN 等并检查项目 | 新 MCP 工具必须补运行时权限映射，不能只在前端隐藏按钮 |
| frontend 路由 execution.ts | tasks、executors、quality-policy 等已存在 | 扩展已有详情入口，新增执行包页面 |

检查来源还包括共享技能 mcp-contract.md、execution-lifecycle.md 及两个执行技能正文。旧文档可参考，但不能作为当前线上能力证明。

### 2.2 本次未核验

未启动 MSP 服务、未调用线上业务数据接口、未完整审计数据库和全部服务实现。工具目录暴露不等于运行行为已通过测试。函数清单是设计责任分配，不是现有函数存在性声明。

## 3. 需求追踪

| ID | 需求 | 技能/运行端 | 平台入口 | 后端及数据 | 验收 |
| --- | --- | --- | --- | --- | --- |
| R1 | 临时环境复用 | 检索、下载、校验、启动 | 执行包 | 版本、文件、兼容性 | 空工作区恢复并执行 |
| R2 | 按目的自主执行 | 解释目的、关键条件、等效路径 | 用例执行详情 | 执行解释及覆盖映射 | 替换辅助条件不遗漏关键断言 |
| R3 | 减少重复动作 | 事件、对象 ID、恢复查询 | 运行详情 | 快照、动作状态、幂等回执 | 提交后断线不重复创建 |
| R4 | 减少确认 | 沿用任务授权 | 授权与人工协助面板 | 授权引用及去重 | 同事项不重复请求 |
| R5 | 减少模型调用 | 稳定动作直接执行 | 包版本及运行性能 | 缓存指标和候选发布 | 冷热运行实测 |
| R6 | 多端一致 | Web、PC 微信、手机独立适配 | 包兼容性、运行环境 | 执行端及版本约束 | 不跨端误用坐标或节点 |
| R7 | 可信结论 | 当前断言及证据 | 结果、缺陷、报告 | 来源、证据、用例关联 | 不用缓存结论冒充当前验证 |

## 4. 总体流程及资产边界

任务开始 → 恢复已有运行或登记新运行 → 读取基准和目的解释 → 从 MSP 检索执行包 → 校验环境及关键条件 → 稳定动作直接执行 → 关键点验证与保存进度 → 局部失效交给 AI → 提交结果及证据 → 发布经过验证的候选包。

| 对象 | 存什么 | 不存什么 |
| --- | --- | --- |
| 业务知识 | 跨运行稳定规则及操作说明 | 本轮业务 ID、日志、结论、脚本压缩包 |
| 执行包 | 完整源码、依赖锁、配置模板、manifest、兼容缓存 | 凭据、cookies、个人登录态、node_modules |
| 执行解释 | 目的、必要条件、可替换项、断言来源 | 擅自改写原用例 |
| 运行事实 | 实际输入、输出 ID、动作状态、偏差、结果 | 用历史结果充当新运行结果 |
| 证据 | 原图、标注图、日志及真实关联 | 用文件 ID 冒充 evidenceId |

完整脚本是正式复用单元，核心代码摘要用于检索和阅读。执行包作为新用途复用文件传输基础设施；不把 zip 伪装成 xlsx，不把任意业务附件自动执行。

## 5. 技能具体修改

### 5.1 两个入口共同修改

| 当前章节/动作 | 修改后规则 |
| --- | --- |
| 主动补齐前置条件 | 先识别测试目的；只严格准备影响有效性的条件，示例值可自主替换 |
| 逐条遵循步骤 | 步骤默认指导路径；允许等效路径，保持关键条件、断言及来源映射 |
| 每条明显适用准备路径均要尝试或证明 | 按成功概率和成本选择适用路径；同根因已证明不可行时不重复穷举 |
| 读取本地经验 | 先查 MSP 小索引，本地按 hash 命中则复用，否则下载 |
| 每步重新理解页面 | 稳定流程直接执行，在切页、分支、提交及验收点验证 |
| 总结上下文 | 及时保存事件及检查点；总结只携带 ID、revision、下一步和未决动作 |
| 异常反复询问 | 读取授权与恢复规则；仅缺少必要外部输入或超范围时询问 |
| 截图与指差 | 普通导航记录动作；关键状态、验收点及失败截图；正式截图保留原图并标注 |
| 预算到达 | 终止同根因盲目重试，切换独立项；不自动将任务包装为外部阻塞 |

执行解释包含 goal、hardConditions、replaceableConditions、assertions、recommendedPath、actualPath、deviations。明确需求优先；标题帮助理解，不单凭标题覆盖步骤中的关键要求。精确金额、边界、权限保持精确；语义预期按语义判断。证据不足单独记录未验证断言，不给整条通过。

### 5.2 Web 专有修改

在 visual-ui-testing/references 新增 execution-reuse.md 和 recovery.md（拟新增），主文短引用。Playwright 函数参数化，优先 role/label/testId；临时 ref 不跨会话复用。未知页面局部观察后生成候选，不扫描全站。稳定函数直接执行不调用模型，真实断言每次执行。

### 5.3 微信专有修改

在 miduo-wechat-testing/references 新增 execution-reuse.md 和 recovery.md（拟新增）。PC pywinauto、Android 无障碍、iOS 分别声明 engine/adapterVersion；复用 run_flow.py 短流程，未知分支退出批量并保存现场。节点需结合产品、页面、对象和微信实例验证；不长期复用裸坐标。PC 回退手机后保留业务对象及已验证结果，重新确认渠道、环境、账号和当前状态。

### 5.4 共享技能及发布

msp-business-asset-management 统一维护包、进度、事实分离契约；metersphere-agent 统一维护能力发现、协议、权限、幂等和错误映射。同步更新引用文件，避免两套正文分叉。实际修改四个技能后，通过 HiFox CLI 按技能 ID 去重同步三个指定 Agent，回读内容和绑定，保留额外文件，核对常驻指令读取当前最新版；本次仅文档不触发同步。

## 6. MSP 页面改造

下列路径均为源码根目录相对路径。新增路由为拟议名称，编码时遵循现有枚举及资源注册规范。

| 页面/文件 | 改动 | 用户动作及状态 | 权限 |
| --- | --- | --- | --- |
| 新增 views/execution/reuse-packages.vue；路由 /execution/reuse-packages | 包列表、详情抽屉、版本、上传候选、验证关联、发布、停用、回滚 | 搜索兼容包、下载固定版本；显示无兼容包、上传中、冲突、拒绝、失效 | READ 查看；RUN 编辑候选；拟新增 PUBLISH 发布/回滚 |
| views/execution/tasks.vue | 详情增加目的解释、覆盖映射、进度、包引用、动作时间线、恢复入口 | 查看下一步、结果不明动作；正常暂停与恢复 | READ/RUN，仍保留既有取消等权限 |
| views/execution/external-executors.vue | 外部 session 增加恢复摘要、最近事件、业务对象及待同步状态 | 查询同 session 恢复；不生成个人任务假 ID | 保持原入口权限，具体事实再次按来源授权 |
| components/business/ms-execution-facts/index.vue | 实际路径、替换说明、断言与原步骤映射 | 原文与实际操作分别呈现；展开历史 attempt | 继承事实来源权限 |
| views/agent/page-object.vue、business-flow.vue | 显示适用环境、引擎、版本引用、关联执行包；补维护能力 | 定位方案候选与正式版本区分 | 既有 READ/RUN；发布按治理权限 |
| 用例执行报告/历史实际组件（实施前定位） | 增加未验证断言、调整路径、误报审查信息 | 不将结构接受显示为独立业务验收 | 既有用例读取/执行权限 |
| 角色管理实际组件（实施前定位） | 注册新增发布权限及菜单资源 | 可查看与可发布分开 | 现有角色管理权限 |
| router/routes/modules/execution.ts、相关菜单和 API 模块 | 注册路由、资源、按钮及请求 | 刷新直达、无权限、空态及服务错误完整处理 | 前后端一致 |

不在业务知识页面加入运行历史正文。新增关联入口按需打开执行中心，并重新检查事实权限。

## 7. 后端函数及 REST/MCP 映射设计

以下执行包接口及类均为拟新增；已有传输、版本、权限和审计实现优先抽取复用。浏览器与 MCP 调用相同应用服务，不各写一套业务逻辑。所有写操作稳定 requestId，更新 expectedRevision；新接口含 projectId 并校验资源真实归属。

### 7.1 执行包服务

新增 AgentExecutionPackageController、AgentExecutionPackageService、AgentExecutionPackageTransferService、AgentExecutionPackageValidator（拟议）。REST 基路径 /api/ai/execution-packages，MCP 工具前缀 metersphere.execution_package。

| 函数 | REST | MCP | 权限 | 主要输入/返回 |
| --- | --- | --- | --- | --- |
| searchCompatible | GET / | .search | READ | projectId、caseHash、engine、environmentRef、cursor → 元数据、兼容原因、nextCursor |
| getVersion | GET /{id}/versions/{versionId} | .get | READ | 固定版本 → manifest、hash、状态、revision；不返回秘密 |
| saveCandidate | POST /candidates | .candidate_save | RUN | manifest、baseVersion、requestId、expectedRevision → candidateId/revision |
| prepareUpload | POST /{id}/uploads | .upload_prepare | RUN | version/candidate、文件名、size、sha256 → uploadId、块大小、有效期 |
| uploadChunk | PUT /uploads/{uploadId}/chunks | .upload_chunk | RUN | offset、chunkHash、字节；MCP 用有界 base64 → nextOffset |
| completeUpload | POST /uploads/{uploadId}/complete | .upload_complete | RUN | 总大小/hash、requestId → 不可变文件引用 |
| getUpload / cancelUpload | GET /uploads/{id}；POST /uploads/{id}/cancel | .upload_get / .upload_cancel | RUN及上传归属 | 丢响应恢复；取消不删除已存正式版本 |
| downloadChunk | GET /{id}/versions/{versionId}/content | .download | READ | offset、length、expectedHash → bytes/base64、eof、sha256 |
| validateCandidate | POST /{id}/validate | .validate | RUN | candidateId、revision、真实运行引用 → 结构/兼容校验结果，不冒充测试通过 |
| publishVersion | POST /{id}/publish | .publish | PUBLISH | candidateId、验证来源、expectedRevision、requestId → versionId/current |
| changeStatus | POST /{id}/status | .status_update | PUBLISH | ACTIVE/DEPRECATED、reason、revision → 新 revision |
| rollbackPointer | POST /{id}/rollback | .rollback | PUBLISH | 已验证历史 versionId、reason、revision → 当前指针；不改历史 |
| getReceipt | GET /requests/{requestId} | .request_status | 原操作权限及调用者归属 | 已提交回执/UNKNOWN；UNKNOWN 不证明未执行 |

发布必须关联适用环境的真实验证记录，校验记录来源、包 hash、用例版本、执行端和断言覆盖。首次验证由本轮授权执行产生，不要求先发布才能运行候选。候选只能在当前授权任务中明确选用，不默认成为推荐包。

### 7.2 目的解释与结果映射

新增 AgentExecutionIntentService（拟议），函数 interpret/saveIntent/getIntent/validateCoverage；interpret 可由 Agent 生成，平台只验证结构、引用及权限，不宣称理解正确。

| 能力 | REST（拟议） | MCP（拟议） | 规则 |
| --- | --- | --- | --- |
| 保存/读取解释 | PUT/GET /api/ai/execution-intents/{sourceType}/{sourceId}/cases/{caseId} | execution_intent.save/get | RUN/READ 加用例来源权限；冻结 contentHash/policyHash、断言与步骤映射 |
| 新版直接结果提交 | POST /api/ai/functional-executions/v2 | functional.execution.submit_v2 | 复用原执行服务、证据及权限；覆盖映射可多对多 |
| 读取新版结果契约 | GET /api/ai/functional-executions/v2/contract | functional.execution.contract_v2 | 返回支持状态、字段、限制、policyHash，按能力协商 |

v2 每项 assertionResult 包含 assertionId、originalStepNums、status、actual、evidenceIds、reason；status 支持 PASS/FAIL/BLOCKED/NOT_EXECUTED/NOT_APPLICABLE。每个原步骤必须有覆盖解释，不要求假装按原顺序点击；辅助操作替换记录 mappingDisposition=EQUIVALENT/REPLACED_GUIDANCE。NOT_APPLICABLE 必须有依据且不计实际执行。重要断言 FAIL 保留整例失败；其他状态按现有平台结果枚举显式映射，不能把 BLOCKED 强塞 SUCCESS。缺陷、计划回写、报告和导出同步支持新状态；旧 submit 保持原 SUCCESS/ERROR 契约，不静默改变历史统计。

### 7.3 恢复能力：分两类来源

| 来源 | 复用 | 拟扩展 |
| --- | --- | --- |
| PERSONAL_MCP task | execution.events.batch、checkpoint.create/resume、租约及 preflight | AgentExecutionCheckpointService 增加 saveProgress/getProgress，日常快照不释放租约；正式暂停仍用既有 checkpoint |
| EXTERNAL_SESSION | executor.run、executor.event、现有事件分页与 revision | 新增 AgentExternalProgressService，save/get/claim/release，租约或所有者 CAS 防止多 Agent 同时恢复 |

拟新增统一外观 REST PUT/GET /api/ai/execution-progress/{sourceType}/{sourceId}，MCP execution_progress.save/get；服务内部按来源分派，禁止伪造跨来源 ID。EXTERNAL_SESSION 另有 POST /claim、/release 和 execution_progress.claim/release。个人任务沿用既有 task.claim，不再建第二套租约。

save 输入 projectId、expectedRevision、requestId、ownerLease（按来源）、state；返回 progressId/revision/eventSequence。get 只返回有界恢复摘要及下一页游标，不默认返回全部日志。快照和对应事件引用应原子提交；必须校验引用事件属于当前来源。

### 7.4 页面对象与流程

AgentPageObjectService/业务流程现有服务扩展 listVersions、saveCandidate、publish、getCompatibleVersion（拟议函数）。现有 page_object.get/business_flow.get 保持兼容；拟新增 page_object.search/versions/candidate_save/publish 与 business_flow 对应工具。仅当现有治理工具不能表达同一能力时新增工具，避免别名绕过权限。

### 7.5 MCP 注册和错误协议

BuiltinAgentMcpToolConfig 注册 schema；AgentRuntimeRoleAccess 增加每个读写动作的权限映射；AgentMcpStreamableService 沿现有连接处理。工具 schema、说明、服务校验、页面权限与契约测试来自同一操作清单。

GET 类型工具只读且幂等；写工具 require requestId，confirm=true 表示执行已经授权的写入，不要求用户每次口头确认。服务端不可把 confirm=true 当权限授权。发布等操作仍受角色和任务授权约束。

统一错误结构 {code,message,details?,traceId?}；HTTP 400 参数错误、401 认证、403 无权限、404 不存在或按既有策略隐藏不可读资源、409 版本/幂等冲突、413 超限、422 不兼容或覆盖规则不满足、503 服务不可用。MCP 返回等价业务 code，不将业务拒绝伪装成功。message 面向用户，技术堆栈只进日志。

## 8. 权限设计及匹配

### 8.1 权限矩阵

| 操作 | 当前或拟议权限 | 资源范围 |
| --- | --- | --- |
| 项目包/元数据读取及下载 | AI_EXECUTION:READ（已有） | 当前用户项目权限 ∩ Token 白名单 ∩ 文件/包归属 |
| 候选编辑、上传、验证 | AI_EXECUTION:RUN（已有） | 同项目、当前任务授权；候选所有者/维护者规则 |
| 包发布、停用和回滚 | AI_EXECUTION:PUBLISH（拟新增角色权限） | 项目内维护发布；迁移不自动授予所有 RUN 用户 |
| 个人任务进度读取/保存/恢复 | READ/RUN（已有）及有效任务租约 | 原任务归属、执行者、revision、resume/preflight |
| 外部 session 进度 | 复用现有 executor 来源权限；具体键需映射实际服务 | 同 session 项目、用户、Token/执行者关系及恢复所有权 |
| 用例解释/结果提交 | 既有用例读取/执行/证据权限，同时校验运行 | 有包权限不自动获得用例执行权 |
| 业务知识读取 | 原业务资产权限 | 不因可读知识而获得运行事实 |
| 人工协助响应 | 现有人工作业权限及接收者规则 | 不允许 Agent 自行批准新增授权 |

PUBLISH 是角色权限，不新增 Token feature scope 或独立密钥配置。若复用项目原文件服务，仍须满足其现有权限；若新包服务复用底层存储，则由包资源权限控制，不能借旧下载接口绕过。发布前修改 PermissionConstants、权限资源注册、角色配置、前端资源码、MCP 运行时映射和负向测试。

外部 session 现有工具与页面存在不同权限入口，实施前必须追踪实际 service/access，而非直接用 AI_EXECUTION:RUN 覆盖 BUSINESS_ASSET 的现有规则。权限收紧时即时生效，下载每块重验。旧 Token 仍关联当前用户，不能凭历史上传回执长期获得读取权限。

### 8.2 授权与反复确认

运行记录 authorizationRefs，包含来源、允许动作、目标、限制和有效范围。它记录已有授权，不自行扩大系统权限。复用当前导航、登录、位置及提缺陷授权。人工请求按 session+请求类型+对象+缺失信息 hash 去重；已响应事项仅在条件变化时重建。验证码、扫码等请求标注为必要协助，不误称重新申请权限。

## 9. 数据设计

表名均为拟议，先检查已有实体和迁移，等价能力扩展现表。

| 表/对象 | 关键字段及约束 |
| --- | --- |
| execution_package | id、project_id、name、current_version_id、status、revision；项目内稳定标识唯一 |
| execution_package_version | package_id/version 唯一；manifest、bundle_hash、storage_ref、engine、schema_version、validation_source、status；正式版本不可变 |
| execution_intent | source_type/source_id/case_id/content_hash；目的、条件、断言及覆盖映射；固定基准版本 |
| execution_progress | 来源唯一；revision、last_event_sequence、state、owner/lease（外部来源）、updated_at；CAS 更新 |
| 既有事件及请求回执 | 原来源复用；requestId+actor+operation 唯一，同键异体冲突；不能只用客户端时间排序 |

不复制证据二进制或知识正文到快照。manifest 包含输入 schema、必需运行时、入口白名单、环境/角色兼容条件、caseHash、页面对象版本、依赖锁 hash、缓存引擎版本。环境配置使用引用。包按项目隔离，第一版不默认跨项目共享；后续共享须有明确授权及来源权限，不将 sourceProjectId 当资源所有者。

迁移新增表/索引/权限资源，不更改历史结果。历史无检查点时标为不可可靠恢复，不编造进度。旧资料可作为候选提取，不自动发布。新旧协议按 capability/schemaVersion 分流，保留回滚开关。

## 10. 副作用与上下文恢复协议

1. 接受任务时恢复已有 source/session，明确重新测试才新建并关联 previousSessionId。
2. 被测对象使用本次业务 ID；动作记录 operationKey、对象、输入 hash、attempt。
3. 提交前写 PREPARED；发送后写 DISPATCHED；查询业务后写 CONFIRMED；结果未知写 UNKNOWN。
4. 平台只能保证记录幂等，不能保证外部 UI 操作与 MSP 写入原子性。断线窗口可能导致记录滞后，因此恢复先查询业务状态，不能依赖日志状态直接重放。
5. 结果不明且无法查询时暂停该副作用路径，继续独立项；不得自动重复支付、领取或创建。
6. 日常保存 progress 不释放租约；主动暂停才创建正式 checkpoint。心跳不代表业务进展。
7. 总结携带 sourceId、progressRevision、lastEventSequence、包版本、业务对象引用和下一步；不复制全部历史。
8. 业务结束与报告归档分别处理；归档失败只重试归档，不重跑业务。

## 11. 缓存策略与 Stagehand 定位

第一阶段实现参数化确定动作，直接跳过模型，不强制引入 Stagehand。缓存方法和定位，每次读取当前结果。缓存键含系统、执行端、引擎版本、页面/流程版本、角色、相关功能条件；动态业务值作为参数。兼容性检查不能仅看 URL 或按钮还存在。

缓存失效只修复相关步骤，候选验证成功后 CAS 发布，保留上一版本。运行指标区分脚本直接执行、引擎 cache HIT/MISS、模型回退；索引命中不等于引擎缓存命中。

Stagehand 托管缓存为可选适配器，不能假设其可完整导出到 MSP。采用时固定 SDK 版本并核对实际 API、服务可达性和数据处理条件。Web 缓存不直接适用于 pywinauto 或手机节点。

## 12. 临时环境与执行包安全、失败行为

执行包提供源码、锁文件、模板及可选镜像 digest。运行端先检查 Node/Python/浏览器/设备能力；固定镜像或远程执行池可后续建设，不要求 MSP 第一阶段托管浏览器。

上传检查实际类型、压缩后及解压后大小、文件数、路径穿越、符号链接、秘密值；不在 MSP Web 进程自动安装依赖或执行包。执行端仅加载明确选定且适用的候选/正式版本，校验 hash；拒绝不兼容时回退 AI 或其他可用包，不用失效缓存强行点击。

页面处理 loading、empty、success、validation-error、permission-denied、network-error、server-error；错误附 traceId。上传失败可查询续传；发布冲突先回读；下载权限撤回立即拒绝。MSP 不可用时记录待同步事实并继续独立业务，但无持久存储就不能保证换机恢复。

## 13. 分阶段实施与测试

| 阶段 | 交付 | 必须验证 |
| --- | --- | --- |
| P0 | 锁定源码、线上能力、页面路由、权限键和已有表映射 | capability/schema 快照；确定复用/扩展/新增清单 |
| P1 | 两技能目的驱动、授权沿用、诊断收敛与关键证据策略 | 辅助值替换、关键边界、不同路径、证据不足等场景评审 |
| P2 | 包索引、文件传输、治理页面、权限与 MCP | 空环境恢复、分块丢响应、hash 错误、跨项目拒绝、撤权下载、发布 CAS |
| P3 | 进度恢复、外部所有权、v2 映射及报表 | 提交后中断、事件重复、租约冲突、旧工具兼容、缺陷关联、状态分母 |
| P4 | Web/PC 微信/手机实测、性能及 HiFox 发布 | 冷热运行、引擎回退、跨端恢复、内容同步回读 |

性能比较使用同批用例、相同环境和数据策略，分别报告冷/热 P50/P95、模型调用及耗时、等待/工具/重试时间、人工请求次数、重复副作用动作、有效执行覆盖率、误报及抽查漏报。通过率不能代替执行质量；不预先承诺具体提速百分比。

代码改造完成须执行相关单元/集成测试、前端类型检查和 lint、生产构建、后端打包、迁移、Docker 构建启动健康检查及核心 E2E；真实命令从对应仓库配置确定，不将本稿示例当成已执行命令。

## 14. 本次文档交付核验

本次修改：仅本 Markdown 文档。未修改平台源码、技能、MCP 注册或 HiFox 绑定。前后端对应设计见第 6～8 节，未宣称实现。

实际执行：PowerShell Get-Content 读取 AGENTS、共享技能契约及既有设计；rg --files 定位页面/服务；rg -n 检索控制器路由、权限和函数；检查本次可用 MCP 工具 description/schema。文档落盘后检查关键章节和文件内容。

未执行：应用单元、集成、类型检查、lint、生产构建、迁移、容器和 E2E。原因：本次为方案文档，未修改应用；这些检查不能验证尚未实施的设计。后续实施在 C:/SoftWare/JetBrains/metersphere 按该仓库实际脚本运行，不编造未核实的准确命令。

已知限制：没有线上行为验收；现有表及权限注册未做完整审计；外部来源具体权限键、用例历史实际组件路径和复用治理能力须在 P0 固定。本文给出了接口级匹配，但不是已经完成 MCP 接入或权限闭环的证明。

需求核对：两个实际技能、目的驱动执行、MSP 资产保存、上下文恢复、重复确认、缓存落地、平台必要性、页面、函数、REST/MCP、权限、数据和验收均已列入方案。
