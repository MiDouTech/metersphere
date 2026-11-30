# 业务资产证据预览验证 v1.0（开发文档-草稿）

## 根因与链路

测试环境实际复现（仅GET）：点击证据418cc5a9-bcb0-4801-a876-b89a23dd5142，旧页面发送顶部当前项目1730402260104683520，服务返回403并跳转no-resource。同一浏览器账号改用真实来源项目100001100001读取，返回200、image/png且有内容。不是证据损坏或需要追加Token Scope。

修复入口：business-assets.vue操作分支→BusinessEvidencePreview→getBusinessAssetEvidence→GET `/business-assets/{assetId}/versions/{versionId}/evidence/{evidenceId}`→BusinessAssetEvidenceController→ExternalExecutorService.businessAssetEvidence。资产及版本通过原BusinessAssetService.versions做当前组织、角色及受限读者校验；确认指定版本引用该证据；SQL按真实证据会话解析来源并校验与资产同组织；复用原evidence方法的源项目读取权限、Token会话归属及解密AAD。没有扩大读取权限，也没有采用snapshot.projectId猜测混合来源。

前端403使用既有handleForbiddenLocally，不改变401及其他全局处理。弹窗呈现loading、图片、带trace的安全错误和重试；切换证据、关闭、卸载和切组织废弃旧响应及释放Blob URL。顶部项目切换不重新绑定证据。无数据库迁移、配置或新依赖，无MCP协议变化；既有business_asset.manage evidence按显式真实来源读取仍保留。

## 实际验证

- `node --test scripts/test-business-evidence.mjs scripts/test-data-assets-components.mjs scripts/test-data-assets.mjs scripts/test-asset-governance.mjs`（frontend）：78/78；新增3项包括真实SFC/API封装、资产/版本绑定、局部403参数、错误重试、异步乱序/关闭/组织切换、Blob释放及选择器变化。网络API为明确stub。
- `node scripts/verify-version-inline-permission.mjs`：实际HTTP错误拦截器的局部403、默认403、401及导航检查通过。
- `npx eslint src/views/test-asset/components/BusinessEvidencePreview.vue src/views/test-asset/business-assets.vue src/api/modules/business-assets.ts`、对应两Vue的stylelint：退出0。最初移除MSR导入时遗漏原有合并保存的使用，eslint发现后恢复，最终通过。
- 在frontend工作目录执行Node20.8.1 `node_modules/vue-tsc/bin/vue-tsc.js --noEmit --incremental --tsBuildInfoFile ../.build/evidence-types-cwd.tsbuildinfo`：退出0。最初在仓库根使用-p执行时出现已有页面组件推断错误；正确frontend工作目录完整重跑通过，不把首次失败计成功。
- Maven3.8.3/Java21，`mvn -o -Dmaven.repo.local=C:/Users/midoo/.m2/repository -Dfile.encoding=UTF-8 -DskipAntRunForJenkins=true -Dtest=ExternalExecutorServiceTests,BusinessAsset*Tests,BusinessGovernanceExceptionHandlerTests,GlobalAssetAccessTests -Dsurefire.failIfNoSpecifiedTests=false -pl backend/app -am test`：BUILD SUCCESS、30项0失败/错误/跳过。`.build/evidence-backend-final.log`。
- 新增后端集成在实际H2/MySQL兼容表执行证据写入、加密与读取、来源SQL解析，接实际MVC controller，验证图片字节和no-store。资产权限边界为Mockito的BusinessAssetService；实际GlobalAssetAccess与BusinessAssetService回归另有覆盖，不声称此fixture为真实SSO/角色集成。拒绝错误版本、未引用证据、不可读资产、跨组织证据、其他Token、来源权限不足。新HTTP测试最初未指定JSON协商而JSONPath失败，明确JSON Accept后30项通过；业务实现没有为此改变。
- `& .build/run-usability-package-final.ps1`：后端package BUILD SUCCESS；打包在上述测试之后且跳过测试，不能把打包算作重复测试。`.build/evidence-package.log`。
- Windows隔离输入生产构建：1701个输入逐项SHA一致（`.build/prepare-evidence-frontend.py`、`.build/evidence-frontend-inputs.json`），保留完整生产插件；Node20.8.1 `vite build --config ./config/vite.config.prod.ts --outDir ../evidence-dist`退出0，6808模块、9m51s。日志`.build/evidence-build.log`。构建期间未改前端输入，既有第三方eval/chunk警告保留。
- Ego space21、本轮脚本`C:/Users/midoo/ego/evidence403-20261130/round-*.mjs`：生产包实际页面及真实MSAxios/Arco弹窗，API/身份为明确合成边界，未改测试站数据。顶部asset-ui-fixture与资产来源不同，第一条证据显示已解码blob图片（naturalWidth=1的合成PNG）；第二条403错误与trace显示于弹窗，hash保持test-assets/business，重试后仍保留页面及错误。精确text等待因显示文案带trace后缀超时一次，后续snapshot/DOM确认实际结果，不将脚本超时当产品失败。
- 截图工具Page.captureScreenshot连续两次超时，未取得图片，不提供虚构截图或声称完成视觉截图验收；实际DOM和hash检查已完成。

## 未执行与风险

Docker镜像构建按用户要求不执行。本补丁正式应用容器启动/健康、部署后的SSO及真实用户端到端须用户合并上游PR并通知部署，未触发CNB或生产部署。无迁移无需迁移执行；本轮数据库集成为H2，不宣称补跑了MySQL/MinIO专项。权限没有放宽，真实缺少源项目读取权限的账号仍应收到弹窗403；低权限真实账号按既有用户要求排除，自动拒绝测试保留。

相关源文件及实际命令见本文和plan.md；本候选须指定独立审查后才提交，审查结论另绑定精确差异。
