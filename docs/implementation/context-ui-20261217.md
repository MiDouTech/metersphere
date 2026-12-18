# 测试上下文与工作台 · 开发追踪草稿

|需求|前端入口|实现|后端与权限|数据变化|验证|
|---|---|---|---|---|---|
|工作台聚焦测试上下文|/quality/overview|Overview，折叠低频工具，保留顶部常用功能与全部路由，运行编号按需展开|/execution-runs、/ai/quality/plans，沿用 accessRouter 和项目权限|无|浏览器核对入口、项目、计划与运行筛选，直达白盒及小程序|
|六类知识|/test-assets/business|business-assets、BusinessKnowledgeEditor 复用 v3 字段|BusinessAssetController、BusinessKnowledgeController，原有业务资产读写校验|使用原字段，异常经验以【异常经验】标明，不更改旧记录|原有草稿、校验与旧格式回归，浏览器核对六类|
|从知识检索关联候选|同一详情抽屉|按标题跳转系统用例与数据搜索，在现有表格选择结果|/case-asset/case/page、/test-data-assets，逐级校验路由和页面资源|不写关联，不自动选择、预约或发布|验证检索词、权限及组织隔离|
|收纳历史同步失败|/test-assets/cases/project|复用 CaseAssetSync 记录抽屉、清除提醒及逐项展开|现有历史同步进度与重试，按钮权限不变|沿用用户、组织、版本本机偏好|旧错误可清除，新失败重新提示，技术标识折叠|

沿用空态、加载、失败和重试机制。仅通过已授权本机隔离环境验证，不访问实际站点，不部署。工作台的测试上下文组织现有入口，ChatGPT 的准备操作仍经 MCP 调用。候选由用户确认，不能从同名推定已关联。

## 实现与兼容性

- `frontend/src/router/routes/modules/quality.ts` 和 `frontend/src/views/quality/Overview.vue` 将白盒、小程序协助、业务实例占用收进“辅助工具”。保留原路径、项目及组织参数、路由授权、个人交接与执行证据入口。运行编号由用户按需展开。
- `frontend/src/views/test-asset/business-assets.vue` 和 `components/BusinessKnowledgeEditor.vue` 继续读取 v1/v2 原文及旧知识。v3 的业务规则和异常经验分别展示普通规则和以 `【异常经验】` 开头的规则。页面导航读取流程、页面与关联流程，操作方法读取分支步骤，数据知识读取前置条件，验证方法读取步骤检查点。没有对应内容时展示空态，不推断未记录的经验。编辑器折叠标识，发布前拦截仅有异常前缀的条目。
- `components/SystemCaseAssets.vue` 和 `datasets.vue` 通过 Vue Router 历史状态接收本组织检索词，最多 100 字，浏览器地址不含正文或标题。组织切换清空检索词。查找沿用跨项目系统目录和数据列表的搜索语义，不创建关系、不读取数据正文。权限变更由路由与后端分别校验。

## 验证过程

1. `frontend` 下以单进程执行 `node --test --test-concurrency=1 scripts/test-knowledge-editor.mjs scripts/test-data-assets-components.mjs scripts/test-quality-run-link.mjs scripts/test-asset-batch-columns.mjs scripts/test-quality-workspace.mjs`，88/88 通过。首次全量 523/529，通过补充缺失的组件授权夹具、保留知识正文语义标题、增加无权目录负例后，`node --test tests/business-knowledge-page.test.mjs` 为 8/8。
2. 首次 Vite 在 4GB 堆上限下停滞，持续大量换页，26 分钟后仅停止该次构建进程。重试使用 `NODE_OPTIONS=--max-old-space-size=6144`，将 GOMAXPROCS、RAYON_NUM_THREADS、UV_THREADPOOL_SIZE 均设为 2。执行 `node --v8-pool-size=2 --trace-gc --trace-gc-ignore-scavenger node_modules/vite/bin/vite.js build --config ./config/vite.config.prod.ts --outDir ../.build/context-ui/dist`，6871 个模块，Vite 报告耗时 5 分 55 秒。调用 `scripts/write-build-manifest.mjs` 默认导出写入基线 HEAD 与隔离产物清单，在 `.build/context-ui` 运行 `node ../../frontend/scripts/verify-build-manifest.mjs` 核验入口及 6 个资源。HEAD 仅标识工作区基线。保留原有 caniuse、混合导入和依赖 eval 警告。
3. 使用单 worker 和本机 Chrome，在 `frontend` 以 `node node_modules/@playwright/test/cli.js test -c ../.build/context-ui/playwright.config.cjs` 配合本地脚本选取文件和端口，禁止外站。已有 live 独立项目通过 11/11，含知识真实校验且未保存、工作台入口和白盒深链。执行流组件通过 6/6。首次 mock 19/20，查找用例时测试夹具未覆盖带查询参数的系统目录请求，改按精确 pathname 匹配。
4. 独立后端使用 `.build/owner/context.jar` 副本，SHA256 为 `03E4BE36F0A449012085B9B67EF266E0C0C7B62BC3ECEEE3F3362DFE7C5427D7`。旧库重启初次未就绪，改为直接打开独立 MySQL 13679 已有测试库，避免重复初始化。仅连接专用 Redis 和 MinIO，启动后 readiness 为 UP。MCP 使用本机发布包 `00E5B175CB48D030F46D00202D3E97D7C3C637A7D2145781207DEFA3C15C3791`，解包到独立目录，依赖复用工作树已有安装，无网络安装。

## 复验结果

- `frontend/tests/business-knowledge-page.test.mjs` 增加上级目录和数据权限校验，保留原有 v1/v2/v3 兼容及语义标题断言。`frontend/e2e/asset-remediation.spec.ts` 第二次复验发现数据页夹具没有返回上传限制和历史迁移进度，补齐后得到 20/20。断言包含六类正文、系统目录查询真实请求字段、数据检索词、页面回显与地址不带标题。这里用本地响应模拟，未据此声称完成真实数据关联。`frontend/e2e/quality-workspace.spec.ts` 验证了真实 v3 校验、预览且不保存，以及五处入口的地址、项目与组织。
- 使用独立数据库的后端回归分别为数据复用和 JTL 3/3、导出跨语言重放 1/1、策略权限 9/9、缺陷交接 1/1、MCP 等 7/7。策略脚本沿用 12 月 16 日的本机适配，仅将 Docker SQL 调用替换为等价本机 MySQL 命令。结束后 readiness 再次 UP，核对路径关闭自建应用、数据库与临时依赖。
- 合计 58/58 个本机浏览器场景通过，其中 49 个仓库脚本场景与 9 个策略等价场景。登录准备步骤未计入。仅支持实际外站的 `msp-live-acceptance-20261027` 和 `msp-weekly-regression-20261028` 没有执行。Docker 镜像构建按用户要求不执行。开发验证不代替部署后的正式验收。
- `node --test --test-concurrency=1 'scripts/test-*.mjs' 'tests/*.test.mjs'` 最终 530/530，0 跳过、取消或待办，耗时 124.5 秒。除单独验证的构建清单外，逐一执行 `node scripts/verify-*.mjs` 九份脚本均通过。`git diff --check HEAD -- frontend` 通过。
- `npm.cmd run type:check` 通过。对基线 HEAD 以来新增和修改的前端文件运行 `node_modules/.bin/eslint.cmd $files --max-warnings 0` 和 `node_modules/.bin/stylelint.cmd $style`，55 个脚本与组件文件、23 个样式相关文件均为零错误零告警。清单与记录见 `.build/context-ui/changed-final.txt` 和 `final-check.log`。
- `node_modules/.bin/eslint.cmd . --ext .vue,.js,.jsx,.cjs,.mjs,.ts,.tsx,.cts,.mts -f json -o ../.build/context-ui/eslint-final.json` 全仓退出 1。1554 个文件中有 158 个未修改文件合计 238 错误与 790 警告。`node_modules/.bin/stylelint.cmd "src/**/*.{vue,html,css,scss,less}" --formatter json --output-file ../.build/context-ui/stylelint-final.json` 全仓退出 2。797 个文件中的 5 处错误分别来自 `src/assets/style/management-review.less` 4 处和 `src/views/bug-management/components/basicInfo.vue` 1 处。逐文件比对确认这些问题均在本轮改动之外，未执行全仓自动修复。若 CI 采用全仓零错误门槛，这些问题仍会阻止通过。
