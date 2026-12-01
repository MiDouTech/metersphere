# 验证记录：业务资产历史兼容与取消加密（2026-12-01）

产品基线：docs/product_md/MSP-业务资产上传边界与历史兼容修复-方案-v1.0-20261201.md；用户本会话明确批准整理文档后实施。

## 需求与实现

|需求|实现链路|证据状态|
|---|---|---|
|旧资产原名称/分类/搜索/分支|business-assets.vue列表/树→BusinessAssetController→browserList→原assets.list；Token默认纯知识链不改|真实HTTP和Vue挂载通过；线上只读复现原问题，本地真实UI已回读旧名称/正文/分类/分支|
|旧正文/分支/证据/版本/审计/切换|浏览器detail/versions/select兼容方法，原READ/reader授权；Vue历史兼容显示和原证据接口，schema2仍结构知识|HTTP/源完整性与Vue挂载及新生产包浏览器验证通过|
|取消新增业务资产加密|migration普通plan JSON、reuse补充正文普通JSON，无configured/protectAll写入；旧密文只读兼容|空key真实预览提交、原记录与两外部session回读，旧密文兼容测试通过|
|敏感内容拒绝而非加密|BusinessAssetSafety.shared路径识别→草稿/发布共用拒绝；migration片段和reuse写入拒绝|HTTP批量密码/accessToken/Cookie/中文秘密拒绝且无持久化；最终统一回归通过|
|执行实例与知识分离|保留schema2知识契约、固定参数/规则；具体输入输出只独立记录；不自动改写历史正文|既有分离/幂等/权限回归持续执行；不声称正则可以识别所有自然语言事实|
|文档/MCP/技能|本文、方案、仓库契约、原生/Node描述和bundle1.6.1、本机四技能共享引用|Node构建和7项通过；服务端未部署，须部署后发现能力|

## 已执行证据

- 两项新增失败回归已先执行：旧名称搜索不返回原名；无key迁移HTTP400。日志.build/legacy-compat-red.log（2失败0错误），不是编造RED。
- 初轮修复编译暴露Java泛型及异常构造签名错误，已修正；首次全回归发现测试把主动发布的CURRENT→HISTORY状态转换误当破坏，已改为核对原正文/hash不变并断言正常状态转换。没有修改业务规则来迎合测试。
- 第一轮214项0失败0错误1条件MySQL跳过，第二轮补历史选择和旧密文兼容216项同样通过；最终218项0失败0错误1条件MySQL跳过；714份Java输入前后SHA一致，legacy-compat-backend-final.log、legacy-compat-source-integrity.json。数字含继承夹具重复执行，不代表独立业务场景数。
- Node执行`npm --prefix metersphere-mcp run build`；`node --test metersphere-mcp/test/knowledge-tools.test.mjs metersphere-mcp/test/businessAssets.test.mjs`，7/7通过（legacy-compat-node-*日志）。
- 前端61/61定向、目标ESLint/Stylelint、全类型通过；原完整插件构建6819模块/9分46秒退出0，1712输入src/config SHA一致、manifest入口核验通过。legacy-compat-frontend-integrity.json，index SHA256 401168befdf13a9da04859844a95862dcd00231ca21f319a2cbc80bb1d550855。

## 线上只读核查

实际在msp.ebcone.net登录页面复现17条占位、无分类、0分支。使用该页面已发出的同源授权请求进行只读GET核查：17资产、17个原名称仍在受控历史接口返回、32个版本、当前版本合计220分支。仅保存ID/当前指针及返回历史的SHA，不保存文档正文或认证凭据，未进行线上POST/修改。

证据.build/legacy-live-readonly-baseline.json。该结果证明当前这些原数据仍能读取，不声称已与部署前数据库备份逐字节比对；本地升级夹具另逐字节验证旧正文/hash不变。普通浏览绝不修改current/status；用户显式迁移/切换才按既有规则更新current及CURRENT/HISTORY状态。

## 尚需验证与限制

代码及构建验证结果见下表；指定独立审查v1.0发现B01已修复，完整复审及实际提交记录另记。本轮无DDL变更，无自动批量转换/删除历史数据。Docker镜像构建按用户要求不执行。新补丁未部署，容器健康、真实SSO/MCP/执行器业务E2E待用户合并部署后验收；当前线上只读调查不是新补丁验收。

原有密文无原钥不能解密，不删除或伪造恢复；新普通业务资产操作不再要求配钥。旧证据文件或原执行系统的独立存储不擅自批量重写。旧格式编辑保持隔离草稿明确提示，不假称保存草稿已替换当前知识。

## B01独立审查修复及最终验证

指定左殇v1.0绑定tree7b1811b08a4e1e17e0ff01ac24b13e927ba04433，发现迁移额外stableRuleJustifications理由可能先入明文计划。真实HTTP先RED：预期400实际200（legacy-compat-b01-red.log）；现commit在operation/plan/item任何写入前调用与草稿/发布相同的整请求secretPath检查，拒绝未关联及嵌套敏感字段。新增回归验证400安全错误、plan原字节不变、无item/operation/record写入，最终218项通过。不得把源码检查当独立实测，审查人证据层级以其报告为准。

|实际命令|最终结果|
|---|---|
|`mvn -o -Dmaven.repo.local=C:/Users/midoo/.m2/repository -Dfile.encoding=UTF-8 -DskipAntRunForJenkins=true -Dtest=Business*Tests,KnowledgeMigrationServiceTests,ExternalExecutorServiceTests,AgentMcp*Tests,AssetGovernanceMcpToolTests -pl backend/services/agent-integration test`|218项，0失败/错误，1条件跳过；主源码真实重编译，714输入前后不变|
|Node前端定向套件、目标ESLint/Stylelint；`node node_modules/vue-tsc/bin/vue-tsc.js --noEmit`（frontend、Node20）|61项/类型/lint通过，完整命令集合沿用前端现有脚本及legacy-compat-*日志|
|隔离副本Node20执行原完整插件Vite生产构建；`node .build/verify-legacy-compat-build.mjs`|6819模块/9m46s，1712输入SHA及manifest通过；未删减插件绕过检查|
|`npm --prefix metersphere-mcp run build`；`node --test metersphere-mcp/test/knowledge-tools.test.mjs metersphere-mcp/test/businessAssets.test.mjs`|Node构建通过，7/7通过|
|`npm run lint-staged`（frontend）|目标Vue stylelint/prettier/eslint全部通过，未改变已构建src字节|
|`mvn -o -Dmaven.repo.local=C:/Users/midoo/.m2/repository -Dfile.encoding=UTF-8 -DskipAntRunForJenkins=true -Dmaven.main.skip=true -DskipTests=true -pl backend/app -am package`|真实package退出0；编译class来自上述刚验证源码，非旧依赖。app315382824字节，SHA256 b071123dc85d8694004f9a6c58e56f3016c209b072f5a363b084f6b70a3958ef；实际嵌套jar的10个变更main class与当前target/classes逐字节一致，legacy-compat-jar-integrity.json|

浏览器使用最终前端包、真实Controller/事务/JDBC-H2与真实复用记录服务，仅身份/外部源适配mock，显式无facts key。实际名称点击→旧正文/分类/分支显示→迁移预览→人工填规范知识→服务端校验→确认迁移→回读2版本和1独立LEGACY记录成功，原快照SHA不变、原片段可读。截图legacy-compat-detail.png和migration.png已查看；一次等待瞬态DONE文本超时（完成刷新重置了预览），随后按真实持久化版本和记录回读核验，未重复提交。该UI流程在B01修补前执行；B01后相同合法无key迁移HTTP回归重跑通过，前端字节未变。B01不冒称再次浏览器实测。

后端包初次哈希检查发生在package结束前，识别到旧包class不一致，未当作通过；等待实际package成功后重新核验10项全部true。新补丁未部署，既有大包/eval/Browserslist提醒未隐藏，真实部署SSO、健康、原执行系统仍需部署后验收。本轮无DDL变更，未重复真实MySQL原DDL套件；条件测试跳过如实保留。
