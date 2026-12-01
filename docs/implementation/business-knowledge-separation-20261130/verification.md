# 业务知识与执行复用记录分离：开发验证记录

实施基线为用户于本会话明确要求实施的 `docs/product_md/MSP-业务知识与执行复用记录分离-实施基线-v1.0-20261130.md`，原文件 SHA256 `6FE1CA6E7200CFC303CBF88E6973A92BAF1DAC8AE611AD3C2EA912EBE765098E`。产品原件中的“未实施”是原交付状态，实际代码与验证状态以本文件为准。

## 实现追踪

|需求|实现与真实链路|
|---|---|
|K01 结构化纯知识|BusinessKnowledgeEditor → business-knowledge.ts → BusinessKnowledgeController/BusinessKnowledgeService → BusinessKnowledgeContract → 不可变 business_asset_version；草稿另表、发布CAS、字段路径校验、实例疑似值逐项说明|
|K02 独立复用记录|资产详情/执行中心独立记录页 → BusinessReuseRecordController → BusinessReuseRecordService；TASK/SUBMISSION读取原事实根、EXTERNAL_SESSION仅补充缺失事实；LEGACY_UNATTRIBUTED不计真实运行|
|K03 默认隔离|REST列表/详情/版本、原生与Node MCP search/get/knowledge_get、executor.context均输出纯知识投影；旧混存仅占位，受控历史和迁移有事实权限且脱敏|
|K04/K05 证据与版本依据|记录源证据归属校验、原图片内容读取；知识/配置/数据引用固定不可变版本；知识编辑器可选授权记录摘要作为依据|
|K06 人工迁移|KnowledgeMigration预览对照 → preview/commit/status/control；原文哈希及版本校验，逐项事务、失败回滚、幂等、暂停/恢复，每次最多推进5项；不自动提炼旧正文|
|K07/K08 权限与并发|沿用用户RBAC、组织/源项目及Token白名单；记录每次读取重新核原配置/数据权限；CAS、稳定请求键、同键异体拒绝及回执重授权；未添加Token Scope|
|K09/K10 数据与秘密|校验数据版本/recordKey/初始使用状态，后续修订保持执行时快照；配置只版本元数据，不resolve；新外部补充事实禁止秘密实际值，必要事实加密存储|
|U01–U03 表格|标题容器撑满Arco单元格，边界竖线垂直居中；操作列固定右侧；业务名称与查看调用相同详情入口|

## 最终本地验证（2026-11-30）

|实际命令/入口|结果及证据|
|---|---|
|`powershell -File .build/run-knowledge-audited-tests.ps1`；内部直接执行agent-integration的Maven定向测试，未跳主编译|210项，0失败、0错误、1项条件MySQL跳过；714份Java源前后SHA不变。knowledge-audited-backend-test.log、knowledge-audited-source-integrity.json。含继承夹具重复执行，不代表208个独立产品验收场景|
|`python .build/usability-native.py --native-only --native-test-filter BusinessKnowledgeMigrationMySqlTests`|实际MySQL8独立临时目录，169/170 DDL、旧数据/索引、唯一键/CAS/回滚及固定引用通过；mysql-selftest/f9c69194/native-suite.log。实例已停止，未连接既有数据库|
|`node node_modules/vue-tsc/bin/vue-tsc.js --noEmit --incremental --tsBuildInfoFile ../.build/knowledge-types-final.tsbuildinfo`（frontend，Node20）|退出0，knowledge-types-final.log无错误|
|变更TS/Vue ESLint、Vue Stylelint、项目lint-staged和定向Node前端测试|全部通过；60/60测试通过。knowledge-ui-tests.log、knowledge-eslint.log、knowledge-stylelint.log、knowledge-precommit-format-complete.log|
|隔离副本原完整Vite生产构建，保留全部项目插件|退出0，6819模块、7分41秒；1712项源/config输入SHA一致。knowledge-build.log、knowledge-frontend-integrity.json。index SHA256 `71ef2a6f00e090cfc092e2e332719b12e3990bcbcabea3bab83b78eef7452efc`|
|`npm --prefix metersphere-mcp run build`；`node --test metersphere-mcp/test/knowledge-tools.test.mjs metersphere-mcp/test/businessAssets.test.mjs`|构建通过；7/7通过，覆盖16新工具与最小schema2上传|
|`mvn -o -Dmaven.repo.local=C:/Users/midoo/.m2/repository -Dfile.encoding=UTF-8 -DskipAntRunForJenkins=true -Dmaven.main.skip=true -DskipTests=true -pl backend/app -am package`|退出0；主class来自上述刚编译的最终源，不冒称再次执行测试。app-3.x.jar 315380029字节，SHA256 `27eaac2861934ac4cec536ea5d440fde96f39206840e022d7f1459a2722ed2bf`；实际嵌套jar的7个关键class逐字节对照当前target/classes一致，DDL169/170存在；knowledge-jar-integrity.json|
|Ego真实浏览器加载最终前端产物，无诊断CSS注入|竖线距列边界1px、垂直中心差0.5px；键盘180→190且刷新保留，鼠标190→225；1000px窄屏横滚1523px，固定操作列右边界947px不变、页面溢出0；业务名称打开详情。knowledge-ui-final.png、knowledge-table-final.png。几何测试HTTP数据为合成视觉夹具|
|Ego真实UI→本地真实Controller/事务/JDBC-H2联调|实际下载schema2模板→上传→结构化编辑→校验/发布→持久化回读成功，schemaVersion2.0、projection KNOWLEDGE、可读Markdown及结构化知识存在；旧Markdown→隔离草稿→camelCase draftId恢复原内容成功，资产数保持2、默认数据无两类秘密标记。knowledge-real-ui-e2e.json、knowledge-real-ui-detail.png|

本地联调身份及记录适配器明确mock；不能替代部署SSO、真实执行器/复用记录全链路。真实Controller浏览器夹具已正常停止。前端完整构建仍有项目既有eval/大包警告，未关闭检查。

## 交付与未执行验证

指定左殇v1.4完整继承审查允许提交代码差异，F01–F05关闭、无残余确认P1/P2；代码批准tree 15daf7128bc8e519f6cd15c466b51d20e02c4e34，patch SHA256 46639b8fcef5c97aac67e26654f13d28276226a06e4eae04b7f16cefa48e854e。最终构建已补齐，本文仅更新验证证据，不改实现；提交、合并及PR以实际Git记录为准。

Docker镜像构建按用户要求不执行。未部署测试/正式环境，未执行部署后应用容器启动/健康、真实SSO和真实MCP业务端到端验收；用户明确部署后才开始正式验收。风险是本地替身不能证明部署权限配置、依赖和真实事实源可用。

部署后服务器执行 `docker inspect metersphere --format '{{json .State.Health}}'`（换成实际容器名），通过已登录页面核对草稿→发布、两次真实运行独立记录及证据、旧资产人工迁移、真实MCP当前角色权限、默认知识无实例回流。个人技能快照已同步本机，但服务端新工具需部署后discover确认，不能宣称当前远程已提供。


## F05最终增量及验收边界

有界元数据/游标分页保留全部历史访问，知识摘要明确最近100候选范围。522记录、坏密文、跨Token/撤权/非首知识引用与全历史无重漏回归通过；前端实际Vue空批续读/上一批通过。REST/native/Node/共享技能同步cursor/hasMore/totalExact，默认不展开事实。代码复审后未更改实现。上表210后端、60前端、7Node及最终产物hash均为F05后重跑结果。此前真实UI下载/上传/发布/草稿恢复链路在F05前执行；F05不改该链路，游标UI由新增挂载测试覆盖，不冒称部署运行验收。

旧page兼容OFFSET仍有大偏移成本；每请求事实展开已移除，候选有界，未做生产容量压测。模板为规范示例，不是真实业务事实。不存在可重建的业务知识向量索引实现；未声称已清理或运行验证不存在的索引。
