# AI测试执行流程协议 v1

版本：2026-12-10。适用于明确发现 `metersphere.execution_flow.*` 能力的授权外部会话。数据准备建设独立，不在此协议内。

## 目标与职责

Agent负责业务操作与判断；执行器观察执行过程，帮助减少无价值重复、局部停滞和提前停止。业务预期、用户范围及安全权限不因建议改变。

原始范围接受后保持可回查；必要步骤未检查不能计完整。完整执行与通过分开：完整检查后的失败可以计完整，受阻步骤不能计完整。未执行、用户排除和外部受阻分别说明，禁止通过减少分母美化完成率。

## 准备及能力发现

1. 沿用现有 `executor.run START` 登记及持续心跳；不为每个步骤重新建运行。
2. 读取当前任务必要资料和范围，记录固定版本。已有信息足够时继续执行，不重复全量加载技能、记忆和页面。
3. 发现工具后用 `execution_flow.plan_save` 登记原始scope、步骤身份和预期hash，分批登记后seal。声明真实宿主能力，不声称观察到未接入的工具调用。
4. 只有阶段上报时声明BOUNDARY_ONLY；禁止据此判断反复读文件或页面往返。ACTION_SUMMARY需要实际工具适配层聚合可公开动作摘要，不采集模型隐藏推理或完整工具参数。
5. 原生能力缺失时保留原生命周期和事实归档，说明新完整性检查未接入；不循环发现工具，不把本机修改宣称为部署。

## 正常执行

- 优先完成当前可执行场景，按依赖选择后续项。复杂、耗时或合理重试不是跳过理由。
- 动作摘要后台聚合，原始范围与关键业务结果持久化。不要每个工具调用都拉建议或要求用户确认。
- 只在CASE_END、BLOCKED、BEFORE_RESUME和BEFORE_FINISH自然边界消费自动建议。
- 默认OBSERVE，观察不等于通知。ADVISE也只提供少量建议，不自动暂停、切页或排除用例。
- 必要复核、跨系统独立核对和正常异步等待可说明目的后继续。可APPLIED/DEFERRED/DISMISSED，拒绝合理建议不受处罚。
- APPLIED只是采纳，不表示已解决；用后续实际步骤/证据确认进展。
- 建议接口异常保持业务继续，脱敏保存原请求待同步。权限/租约失效和用户停止沿用原规则，不以低干扰为由绕过。

## 局部阻塞与恢复

保存具体缺失条件、真实观察依据、已完成与剩余步骤、所需支持和恢复位置。继续不依赖该条件的工作；依赖未满足不能盲目执行。相关阶段结束及交付前检查回补，不定时反复查询未变化的外部条件。

资金、审核、补发等操作结果未知时保留原身份，先读回业务状态或回执，不能换键重发。恢复与重放业务操作是两回事。执行包BUSINESS_WRITE节点UNKNOWN时也遵守此规则。

用户明确排除须保留依据，不由建议服务把SUSPENDED改为EXCLUDED。全部剩余项确实依赖外部条件且其他工作已执行时，可如实受阻收尾；不要求无期限保持心跳。用户停止立即生效。终态后的补测引用真实previousSessionId，不覆盖原执行事实。

## 知识与执行包复用

- 知识读取账本固定asset/version/分支/目的/内容hash和授权上下文。缓存内容存在且一致时复用；版本或目的变化只补读缺口。
- 账号或项目身份改变后重新授权，不凭缓存跨用户读取。需要检查当前版本时先读元数据，不能静默替换本轮固定依据。
- 阶段性稳定流程可先保存事实再沉淀纯业务知识，帮助后半程和重复执行。实例值不写知识，事后发布知识不倒填原始运行引用。
- 执行包采用固定版本和bundle hash，按声明契约传递输入输出。旧包无契约继续单包使用，不自动推断组合能力。
- 声明覆盖不等于实测；组合仍须检查原用例全部必要预期，失败或受阻不被转换为通过。

## 收尾

新协议先 `completion_review`，把planRevision/reviewHash带入FINISH。READY/RUNNING、无说明PENDING或未知操作仍存在时继续完成或核对；真实外部条件受阻保留原因。普通建议关闭不影响原始事实和范围核对。

回读业务结果、独立事实、归档及知识处理，分别报告。准确率需要独立复核；无证据时显示UNKNOWN，不能把通过率当准确率，也不能用建议采纳率冒充纠偏效果。

## 宿主接入

Node工具包提供 `createExecutionFlowHost`、`executionPlanner`、`knowledgeReadLedger` 和 `packageComposition`。它们是显式辅助模块，不会自动接管任意Agent浏览器或工具。宿主负责调用边界、提供经授权且哈希校验的包入口、持久化待同步请求及响应AbortSignal。

技能规则不内嵌策略阈值；使用服务器带版本策略。若新协议与用户明确范围冲突，用户范围优先，保留审计说明而不是伪造执行结果。


## 边界澄清

相同目的的读取若确有新增且与当前任务相关的信息，继续定向读取，并记录NEW_INFORMATION或新信息指纹；不能仅因动作重复就跳过。建议失败或超时不得触发业务AbortSignal。用户停止、原有权限或租约失效仍按原中止规则处理。

缓存命中之前由宿主确认当前授权仍有效；同身份下撤权、授权过期也需重新校验，不能只检查账号/项目是否改变。authorizationContext应包含可失效的授权代次，不保存Token实际值。账本函数只作读取决策，不代替权限验证。

未知业务写入未核实时，正常FINISH仍被完整性检查拦截。穷尽独立工作后保存原UNKNOWN和检查点，报告具体支持需求；不要持续空转。用户要求停止时可CANCELED结束，未知状态仍保留；不能把未知写成失败/成功来通过收尾。


## 实现契约补充（2026-12-10审查修订）

1. 用例来源范围用 `case:<caseId>`（或同时提供caseId的原始caseId）作为运行scope和itemKey，登记时提交caseId、caseHash和全部原始步骤。不能用另一条较短用例替代。原始步骤无持久id时，使用固定caseHash下的 `position:1`、`position:2`；expectedHash仍是原始expected文本UTF-8的SHA256。自由检查点明确为HOST_DECLARED，不冒称独立校验的完整原始用例；至少保留一个必要步骤。
2. 已登记完整草稿可 `items:[], seal:true` 单独封存；空范围不能封存。FINISH的每项key/result必须与已保存事实一致：COMPLETED内任一步骤FAIL则该项FAIL；SUSPENDED/EXCLUDED及必要步骤全部NOT_APPLICABLE的条目为NOT_EXECUTED；不能重新手写PASS覆盖。completion_review的checkpointResults给出允许的逐项key/result，补充真实actual/reason后提交。
3. 步骤观察使用Node `flowObservationRequestId(sessionId,itemKey,stepKey,'STEP_RESULT')` 生成 **executor.event的requestKey**，上报 `type:OBSERVATION, stage:FLOW, errorCategory:NONE, outcome:RUNNING` 和实际观察摘要/可选evidenceId。回读真实event id或其evidenceId作observationRef；不能拿一般心跳或其他条目的截图代替。resultRef若传入须等于该观察引用。
4. 未知操作保存为条目顶层 `unknownOperationRefs`，不会因再次暂挂、恢复或覆盖旧suspension而消失。恢复时 `resolvedOperations:[{requestId,resolution:'CONFIRMED_EXECUTED'|'CONFIRMED_NOT_EXECUTED',observationRef}]` 逐项核对；该观察requestKey按 `flowObservationRequestId(sessionId,itemKey,原operationKey+'@suspension:'+item.suspensionRevision,'RECONCILE')` 绑定。另用stepKey为 `suspension:<当前suspensionRevision>`、purpose为RECOVERY的观察证明恢复条件；事件须在本轮suspendedAt之后。FAILED/BLOCKED不能证明恢复条件已就绪。恢复只解除执行阻塞，不重放业务写入。
5. EXCLUDED必须引用现有用户纠正指令id，指令正文格式 `EXCLUDE <itemKey>\n<用户范围变更依据>`，并传userRequested:true；通用事件不接受。未知写入未核实前不能排除。用户指令仍保留原创建者及历史，不能由建议模块生成排除指令。
6. 边界progressRevision使用当前planRevision；过时边界静默不投递。旧回执重读会按当前模式、计划版本、建议状态和过期时间过滤。窗口自然滑过为EXPIRED，只有明确完成/进展才称RESOLVED。读取历史不触发新建议。
7. ACTION_SUMMARY采用有界后台串行批量发送；recordActivity不等待网络。boundary/close有界等待在途摘要；未确认时本次不取建议，业务继续。覆盖缺口发诊断并降级，不冒称完整观察；宿主重送原待同步请求后，使用真实原生回执的requestId、throughSequence及acceptedSequences/duplicateSequences调用confirmActivityThrough；不能只用最大序号猜测缺口已补齐。回执核对或完整新观察窗口后可恢复当前宿主建议，不需终止业务或重开运行。
8. 组合宿主必须提供sourceKey（稳定项目/来源身份）、compositionKey（原始范围条目身份）、persistOutput/readOutput（经授权的不可变结果引用）。检查点只存引用/hash/布尔断言和动作状态，不保存完整输出。组合指纹绑定来源、固定包、依赖、输入和断言，变化后不能套用旧确认。readOutput须回读同一不可变结果，hash改变拒绝恢复。
9. 包入口签名为 `run(context,input,signal)`，context包含operationKey、nodeKey、sourceKey、compositionKey、compositionHash、checkpointKeys。业务请求和回查复用operationKey。输入/下载/发出前取消记录FAILED且sideEffect:false；调用已发出但结果未知记录UNKNOWN且保留sideEffect:true，禁止自动重放。已收到结果而断言失败属于已完整检查的失败，返回complete:true、passed:false，不能当未知写入，也不能将complete当通过。
10. `runComposition`的checkpoint收到完整 `CompositionProgress`，其中nodes与actions两部分均要保存。使用 `createCompositionProgressWriter(client,identity,当前progressRevision)` 对接现有execution_progress.save；先claim现有owner/保留原task lease。writer初次读取当前进度，保留CAS/请求身份和原knowledgeLedger/stage及其他动作，组合按compositionKey存于服务端管理的state.executionCompositions，state.executionComposition为当前指针；恢复使用readCompositionProgress(state,compositionKey)。服务端也在同一CAS内保留其他恢复字段并保护未核对动作，已有未知操作不能通过新组合或其他客户端的阶段写入清除。不要只保存nodes，否则服务端收尾看不到actions里的未知副作用。UNKNOWN经真实回查后才可转换为同身份CONFIRMED及合法结果引用。
11. 监控展示原始分母、就绪项分母、失败判定、最近可观察进展和已保存的待确认步骤。它不是宿主隐藏推理或实时浏览器位置；缺少证据显示未知。策略版本/间隔/限额读自服务端，不由技能硬编码。


## 第二轮审查修订的恢复规则

- 每轮恢复先回读并验证父节点不可变输出及hash，再允许子节点发出写入；宿主内存outputs不作为已验证依赖。合法DAG不要求输入数组预先按拓扑排序。
- MANUAL和READ_ONLY的RECONCILE_REQUIRED不会因再次调用runComposition就自动重执行。明确未发出的BUSINESS_WRITE故障仍可按原operationKey恢复；UNKNOWN始终先核对。宿主persistOutput/readOutput能力在任何包入口调用前检查，缺配置时可降级为独立业务检查，不因此越过测试用例。
- 组合进度写入保留同来源其他阶段资料和非本组合动作；权威未核对操作位于progress.state.actions，不能只看nodes。服务端pendingEpoch/pendingSince随动作进入未知阶段生成，不因知识账本更新改变。
- EXTERNAL_SESSION的组合UNKNOWN核对：读当前actions中的nodeKey、operationKey和pendingEpoch，使用 `flowObservationRequestId(sessionId,nodeKey,operationKey+'@progress:'+pendingEpoch,'RECONCILE')` 登记真实回查，type=OBSERVATION、stage=FLOW、outcome=PASSED。事件须在pendingSince之后。将该event id放入节点/动作reconciliationRef，并记录resolution。CONFIRMED_EXECUTED保持sideEffect:true并改为CONFIRMED；CONFIRMED_NOT_EXECUTED改为FAILED、sideEffect:false，后续受恢复契约控制。不要拿旧轮次证据重复清除新的未知写入。
- TASK继续使用原lease/ownership；组合UNKNOWN须引用本任务同一原生步骤（step_id=operationKey）pendingSince之后新增且AVAILABLE的已校验证据，作为reconciliationRef。证据归属与当前持有人在服务端核验，不能跨任务引用。
- 若同一未知动作也登记在Flow条目暂挂中，同一次真实回查可以为两个恢复记录登记各自用途/轮次的观察引用，共用实际证据；无需重复业务写入或反复打开页面。
- STEP_RESULT证据须在本条目首次执行开始之后；已有确定PASSED/FAILED与步骤verdict必须一致，BLOCKED不能判完整。仅网络请求成功、业务预期尚未判断时用RUNNING，不把传输成功混作步骤通过。
- 初始计划只接受定义字段，不能预填运行时间、步骤verdict或服务端元数据。读取计划保持原run.scope顺序，复杂项不会因字母排序被重新排到后面。
- 已有用户明确范围变更时，执行者可据原请求登记对应条目的可追溯EXCLUDE指令，不要求用户重复授权；建议服务本身不能生成或执行范围排除。

## 第三轮审查修订的独立推进规则

- compositionKey必须是本来源的真实条目：EXTERNAL_SESSION使用run.scope中的itemKey；TASK使用本任务的运行用例ai_execution_case.id。每个TASK业务写入节点通过operationKeys把nodeKey映射至本任务、本运行用例的真实ai_execution_step.id；组合hash固定该映射。不能以同任务其他步骤的截图解除未知写入。
- 同来源可保存多个原始条目的组合；writer只更新当前槽位，保留其他槽位和actions里的未知操作。独立条目可以继续执行，所有未核对动作仍参与最终收尾检查。客户端不得手写覆盖服务端管理的executionCompositions。
- nodes和actions必须一一对应同一operationKey，禁止重复键、漏映射及相互矛盾状态；服务端从同一规范动作集合校验并持久化，不能检验第一条却保存最后一条。
- 已确认输出暂时不可回读时，保留确认历史及安全的verificationIssues，本轮不将它作为已验证依赖，继续其他独立节点；不能重放已确认写入。权限、租约或用户停止仍按原规则中止。
- 暂挂必须引用真实OBSERVATION、DEVIATION、FAILED事件或本会话证据；心跳不能替代阻塞观察。共享真实前置条件可复用同一观察，不要求每个相关用例重复查看页面。

- 包加载、入口执行、输出持久化与确认输出回读各阶段统一识别全局身份/租约失效（TOKEN_EXPIRED、TOKEN_REVOKED、AUTHENTICATION_REQUIRED、LEASE_LOST、SOURCE_IDENTITY_CHANGED），先尝试按原权限保存FAILED或UNKNOWN检查点，再停止整个组合调度；不能把这类失效当普通单节点故障继续业务写入。检查点保存本身失败也不会继续调度。
- executionCompositions为服务端管理字段，首次请求不能仅用该字段注入槽位；必须通过合法executionComposition/current envelope写入，服务端统一产生槽位和收尾actions。
