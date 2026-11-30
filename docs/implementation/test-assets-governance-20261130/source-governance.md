# T1 来源治理开发证据（草稿）

本文件保留开发过程记录；最终统一Maven/真实MySQL与最终v4浏览器来源治理证据见verification.md。未知来源、人工或混合版本保持可见，不存在未经实现的待核对状态。

## 真实来源与范围

生产者AgentExecutionArchiveService以transferFileWithId("arc-"+archive.id)保存归档文档；独立测试数据用UUID.nameUUIDFromBytes(archive.id+":dataset")的不同arc ID，archive.dataset_id另存。策略依赖真实archive行、项目和精确ID，完全不按execution文件名前缀排除。

自动发现与显式导入采用同一策略；已排队且所有版本都为系统文档的QUEUED/RUNNING/FAILED任务改为SKIPPED。混合文件族显式导入拒绝，保留所有文件。

168迁移只隔离全部映射来源均能证明为系统文档、且不存在人工版本的资产。保留文件、版本、引用。默认列表及分类计数排除未恢复隔离项；原详情/版本仍可读取。records/publication/lease消费拒绝由data_schema同步实施。

## 接口

GET /test-data-assets/legacy/system-items?projectId&page&pageSize返回total及items(id,name,revision,sourceReason,quarantinedAt)。组织资产READ与原文件项目READ共同约束可见性。

POST /test-data-assets/legacy/system-items/{id}/restore?projectId，body为expectedRevision和requestId。READ+UPDATE权限、源项目读权限、组织/资源归属、悲观锁与revision检查；请求相同重放，相同请求标识换参数拒绝。恢复只改变隔离状态，保留内容与原有版本；事务保证恢复状态和幂等回执原子写入。控制器使用既有DataAssetExceptionHandler安全错误及诊断协议。

## 验证

- `javac -proc:none @.build/source-governance.args`：exit0，scratch编译Policy/GovernanceService/Controller/LegacyAuto/LegacyService及回归测试，未覆盖全模块编译。
- `python .build/source-governance-native.py --native-only`：复用usability-native隔离初始化/停止策略，仅替换Maven调用为scratch Java运行器；13326新数据目录，不连接真实服务。
- 最终exit0：`.build/mysql-selftest/1ca70f67/native-suite.log`，2个真实MySQL测试（断言覆盖多边界）。
- 覆盖：系统归档排除、同名前缀用户文件/独立execution-data/跨项目文件保留；聚合inventory语法；迁移保留人工版本；RUNNING任务SKIPPED；分页；原项目无权限；revision失败；恢复与幂等重放/参数冲突；恢复请求入库CHECK约束故障注入并验证事务回滚；原版本保留。
- 早期运行暴露测试临时表连接及INSERT列数问题，已修复fixture，最终业务测试通过；不将这些环境fixture失败冒称基线业务红测。

## 集成验证与边界

尚待根统一Maven、前端类型/lint/build、浏览器来源治理drawer和MCP端到端验证。未操作真实环境。Docker镜像构建按用户要求不执行。正式部署验收待用户部署。数据库迁移只通过精确可信来源分类；没有证据的未知来源不隔离。未增加外部监控/通知平台。


后续验证：SourcePolicy现采用CAST(... AS BINARY(256))并实际通过H2原LegacyService回归；最终组合原生MySQL日志`.build/mysql-selftest/61d81bc0/native-suite.log` exit0，来源2测试再次通过（包含org锁+恢复回执原子回滚）。新增authorizeRestore(project,id)供原生MCP回执重放前检查当前组织/角色及源文件项目关联；restored=true不阻碍正确重放。恢复加组织行锁，保证跨资产复用同一requestId也按幂等冲突处理。
