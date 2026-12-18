# 前端全量回归追踪 · 开发草稿

|需求|入口|实现|后端|配置|验证|
|---|---|---|---|---|---|
|全量静态检查|frontend/package.json|vue-tsc、ESLint、Stylelint|接口契约|不使用全仓 --fix|记录增量与基线失败|
|前端脚本全检|frontend/scripts、tests|Node test 与 verify|模拟或静态读取|1 worker、仅本机|分别汇总|
|生产构建|frontend/config/vite.config.prod.ts|独立目录打包与 manifest|无部署|保留现有 dist|检查产物哈希|
|浏览器|frontend/e2e|Playwright|仅回环及本机模拟|不触碰 owner、无真实外联|逐套说明执行或跳过原因|
|目录键盘选择|用例导入 → 项目目录|case-asset-selector 原生按钮，显示焦点与选中状态|沿用现有 selectCatalog 和 loadCases，权限与加载失败处理不变|无数据变更|UI 一致性、键盘与跨目录回归|

仅执行本机测试。禁止访问公网、使用实际账号或任意外部写入。全量 lint 使用等价只读命令，避免改动历史文件。脚本级测试不运行网页预览生成器。

### 追加验证范围

|需求|入口|实现|后端|配置|验证|
|---|---|---|---|---|---|
|计划与评审交接|计划关联卡|补充 HandoffCard 子组件边界|沿用现有 API 夹具|仅测试依赖|复跑全部关联断言|
|权限守卫|系统参数页直达|加载 projectContext 的真实路由判断|不调用登录与切换接口|仅测试依赖|复跑系统角色与路由断言|
|数据入口|测试资产 → 测试数据|核对 datasets 路由声明、允许与拒绝|不改业务权限|修正测试授权样本|验证项目文件权限不能代替测试数据权限，隐藏页面仍拒绝|
|数据治理预览|测试数据 → 治理预览|操作列固定在右侧，保留补充说明按钮与禁用条件|原接口不变|无数据变化|重跑真实 Arco 表格与列断言，保留业务标题与查看打开同一详情的验证|
|工作台测试维护|四个 test-quality 脚本|仅规范新增测试代码与改动行|夹具边界不变|不变|复跑 Node 与 ESLint|
|身份授权和幂等创建|个人接入、用例库、执行和导出|核对真实弹窗及返回值|functional/case/create、个人令牌、缺陷文件下载|新建专属隔离库，使用真实请求编号|旧 Scope 不改变角色授权，停用令牌后拒绝读取，400 不得视为已创建|
|系统角色进入门禁策略|导航栏 → 项目弹窗|只读所属组织复用已授权组织列表|沿用导航栏 switch-option，不提前请求需要独立权限的 option/all|无需扩大角色权限|页面与权限测试验证未发起管理接口，保留全局 403 处理|

## Node 回归

下列命令均以 `frontend` 为工作目录。将 Node 堆限制为 384 MB，单 worker 执行。原始日志保存在本机忽略目录 `.build/full-frontend`，不提交临时状态、原始错误或凭据。

- `node --test --test-concurrency=1 'scripts/test-*.mjs' 'tests/*.test.mjs'` 首轮涉及 62 个文件、529 项，483 通过、46 失败，0 跳过、取消或待办，耗时 1547.7 秒。
- 41 项因关联卡片测试未识别 HandoffCard 中断，3 项因权限守卫新增 projectContext 依赖中断。补充测试依赖后执行 `node --test --test-concurrency=1 scripts/test-msp30-review-regressions.mjs scripts/test-plan-review-candidates.mjs`，70 项全部通过，耗时 188.9 秒。原测试断言不变。
- 另两处失败可追溯到 HEAD。数据治理预览表的操作列没有固定，已设为右侧固定并给出 120px 宽度。业务资产标题按钮现有结构含标题 span，断言改为同时检查按钮类型、处理函数与实际标题绑定，查看链接仍须调用同一详情函数。`node --test --test-concurrency=1 scripts/test-asset-batch-columns.mjs` 3/3 通过。
- 数据集列表和详情均要求 `TEST_DATA_ASSET:READ`，旧导航测试误用 `PROJECT_FILE_MANAGEMENT:READ`。保留正确权限打开页面的断言，补充项目文件权限不适用及自定义 UI 隐藏后拒绝的验证，不改业务权限。`node --test --test-concurrency=1 scripts/test-execution-navigation.mjs` 10/10 通过。
- 修复后再次执行全量 Node 命令，529/529 通过，0 跳过、取消或待办，耗时 372.0 秒。首轮日志与复跑日志分别为 `node.log` 和 `node-final.log`。
- 统一相关测试代码后，单独复测四个工作台脚本 30/30、三个已调整的历史脚本 42/42，再跑同一全量命令 529/529，0 跳过、取消或待办，耗时 149.5 秒，见 `node-clean.log`。

## 静态检查

- 依次运行 `node scripts/verify-*.mjs` 对应的单文件命令，构建清单单列。首次 8/9，仅 UI 一致性失败。用原脚本规则逐一比对分支所有增删改源文件，HEAD 为 119，首次回归时为 117，仓库阈值为 116。项目目录点击区域由 div 改为原生按钮后重跑 `node scripts/verify-ui-consistency.mjs`，116，通过。该数字仍代表历史存量问题。
- `node_modules/.bin/eslint.cmd src/components/business/case-asset-selector/index.vue e2e/quality-case-library.spec.ts` 通过。Stylelint 报目录按钮 CSS 属性顺序，限定该组件执行 `node_modules/.bin/stylelint.cmd src/components/business/case-asset-selector/index.vue --fix` 后通过。
- 两处界面修改后重跑全套非产物脚本，9/9 通过，包括接口、权限覆盖、布局、路由、SFC 和 UI 一致性。命令为 `Get-ChildItem scripts/verify-*.mjs -Exclude verify-build-manifest.mjs | ForEach-Object { node $_.FullName }`。
- 首轮 `npm.cmd run type:check` 通过。生产构建执行 `node_modules/.bin/vite.cmd build --config ./config/vite.config.prod.ts --outDir ../.build/full-frontend/dist`，包含更新后的目录按钮与治理操作列。6871 个模块，耗时 8 分 56 秒。通过 `scripts/write-build-manifest.mjs` 的默认导出向隔离产物写入 HEAD 基线及入口哈希，在隔离目录执行 `node ../../frontend/scripts/verify-build-manifest.mjs` 校验通过，核对 6 个入口资源。清单中的 HEAD 仅标识基线，工作区存在未提交变更。
- 全量首轮只读 ESLint 检查 1554 个文件，169 个文件有问题，343 错误、1450 警告。全量 Stylelint 检查 797 个文件，历史文件 `management-review.less` 4 处、`basicInfo.vue` 1 处，均为属性顺序和空行。按 `git diff --name-only --diff-filter=ACMRT HEAD` 与 `git ls-files --others --exclude-standard` 合并得到改动文件清单，执行 `eslint <files> --max-warnings 0` 和 `stylelint <vue-files>`。首批 45 个文件 ESLint、20 个 Vue 文件 Stylelint 均通过。

## 浏览器验证边界

单个 Chromium worker，禁用外网解析和服务工作线程，不保存会话录像与追踪。使用临时 Playwright 配置切换三个本机端口。5189 为执行摘要组件和显式请求夹具，15376 为独立静态产物和 Playwright 路由夹具，15377 为同一产物与隔离 live 后端，沿用专属本机登录态与测试计划。真实导入限定两个指定来源用例，预约按本次创建返回的编号释放。执行包测试只使用读路径。浏览器命令为 `node node_modules/@playwright/test/cli.js test -c ../.build/full-frontend/playwright.config.cjs --output ../.build/full-frontend/<suite>-results <spec...>`，其中临时运行脚本与登录态不随代码提交。

### 核心浏览器结果

- 执行摘要和策略隔离组件 6/6。页面夹具首轮 15/19，旧来源治理路径、全局资产版本接口以及登录与项目上下文夹具修正后 19/19。补测了数据治理预览的真实 Arco 固定列标记和按钮操作。
- 隔离 live 后端首轮 11 通过、1 跳过、1 失败。JTL 旧后端只返回基础计时字段，执行包上传缺少专用 ZIP。另建空数据库和独立服务，使用 SHA256 以 `69412C05` 开头的新应用包，迁移至 3.7.2.195，readiness 为 UP。补充专属 Playwright 脚本 ZIP 和对应清单，复跑 JTL 与执行包 3/3。两轮按相同用例去重后 13 项均有通过记录，覆盖 JTL、Apifox、白盒、预约与释放、执行历史、计划回执、跨目录导入与重复导入、执行包读取和 ZIP 哈希核验。
- 此阶段 12 份脚本共 38 项均有通过记录，含分支最初涉及的全部 9 份测试。组件和页面夹具只验证前端，不能替代实际后端验收。

### 扩展隔离环境

为避免改动任何已有项目，在忽略目录 `.build/full-frontend/accept` 使用独立进程及独立端口初始化空 MySQL、Redis、MinIO 和本地 Java 服务，使用专属数据库执行 `deploy/quality-verify/case-export-fixture.sql`。本机入口 15173、15174、15175 只转发到隔离后端 18081，管理端口 17672。旧套件依赖的 MCP 安装包由 `npm.cmd pack --offline --ignore-scripts` 生成，离线安装缺缓存后，将包解压至专属测试路径并关联工作树现有依赖。未验证从公网新安装。

- `msp-live-acceptance-20261027`、`msp-weekly-regression-20261028` 要求实际外部站点。
- 本机未安装 Docker，按用户要求不执行镜像构建。原 `quality-policy` 测试在 beforeAll 中直接调用 Docker。使用临时副本将三处 docker exec 替换为对独立 MySQL 端口 13679 执行同一 SQL，保留原始测试断言。首轮等价检查 6 通过、3 失败，涉及编辑角色无新建草稿按钮与缺少历史导入样本。按已有角色授权补充对应的 5 条 UI 资源记录，以及一份本机项目策略和真实迁移映射后，7 通过、2 失败。不能据此宣称原容器套件通过。

### 扩展回归发现及修正

|场景|观察结果|修正及核实|
|---|---|---|
|创建用例后搜索为空|请求缺少必填 requestId，HTTP 400 且业务错误嵌套在 data 中，旧脚本只检查外层 code|三个创建场景补充独立请求号、HTTP 200 和有效用例 ID 校验|
|角色变更、缺陷附件|原内部导出误用普通上传路径，普通上传拒绝 BUG_EXPORT|由后端单独修复后，在 A6A69E… 包上验证 ZIP、XLSX、哈希和重放。校验旧 Scope 变更不影响角色授权，禁用后拒绝同一文件下载，1/1 通过|
|真实 MCP 调用|旧断言依赖逐项功能授权、旧证据错误码、已下线的功能按钮和固定版本号|按当前身份权限、用例级证据与实际打包版本检查，保留冲突、撤销、无效证据、越权等失败断言。用例库、评审、个人执行及导航共 7/7 通过|
|导出|批量操作已移至顶部，分页仍在底部。独立实例默认关闭可选 WebSocket|更新操作定位，保留分页、可见性和视口裁剪断言。仅在隔离实例开启 15175 回环来源的 WebSocket，真实验证阻断后降级|
|跨客户端重放|原生两次 start 成功，stdio 报 AI_EXECUTION_INTERNAL_ERROR。临时代理在内存逐字段比对请求摘要，四个字段和全部嵌套内容相同。仅改变 Accept-Language 可复现|后端修正隐式语言导致的请求哈希冲突。验证脚本增加安全阶段与错误分类，区分工具拒绝、解码故障和重放 ID 错误|
|门禁编辑角色|独立库确认编辑角色有 READ 和 MANAGE。页面调试确认两个权限、页面资源、路由可见性都为真。进入策略页后，隐藏的项目弹窗请求组织管理接口收到 403，导致全局跳转|只读所属组织直接使用已有的授权组织列表，保留全局 403 行为，追加浏览器断言确保登录和进入策略页时没有触发组织管理接口|

## 最新生产产物复验

组织请求修正后，执行 `node_modules/.bin/vite.cmd build --config ./config/vite.config.prod.ts --outDir ../.build/full-frontend/final/dist`，6871 个模块，5 分 10 秒，通过。按同一流程写入清单，在 `.build/full-frontend/final` 执行 `node ../../../frontend/scripts/verify-build-manifest.mjs`，6 个入口资源校验通过。独立应用包 SHA256 为 `D30CA820F8E4F569629982C12A899073CC0A38EFA1044958C67B8118FF2364CD`，运行前后 `/actuator/health/readiness` 均为 UP。验证后只关闭本轮自建临时实例，核对 PID、进程路径和端口，未停用原有服务。

以下 56 项使用同一套最新前端产物。原仓库 Playwright 测试 47 项通过，独立 MySQL 等价测试 9 项通过，不另计登录准备步骤。未运行两套固定外站测试。浏览器隔离脚本为本次运行临时工具，均位于忽略目录；重建环境时应使用真实的独立资源，不要复用他人的登录状态。

|运行组|场景|结果|范围|
|---|---|---|---|
|flow|execution-flow|6/6|Vite 隔离组件与请求夹具|
|mock|asset-remediation、data-governance、information-architecture|19/19|静态产物和本地请求夹具|
|live|quality-apifox、quality-case-library、quality-reservation、quality-run-link、quality-whitebox、quality-workspace|10/10|已有独立 live 后端，真实计划与用例、受限本机 Apifox、受控失败场景|
|auth|execution-reuse、quality-jtl|3/3|D30CA… 后端，含真实 ZIP 上传及哈希核验|
|bug|mcp-bug-transfer|1/1|D30CA… 后端，含令牌撤销|
|mcp|mcp-case-library、mcp-review、personal-agent-execution、remediation-navigation|7/7|D30CA… 后端及本机已打包 MCP|
|export|case-export-recovery|1/1|D30CA… 后端，原生与 stdio 导出重放、XLSX、XMind、哈希、停止和重试，耗时 38 秒|
|policy|quality-policy 等价执行|9/9|D30CA… 后端和独立 MySQL。含读、编辑、发布分权、撤销 403 保留草稿、旧策略导入幂等，耗时 33.9 秒|

开发自测没有部署到外部站点，不作为部署验收。执行 `node --check scripts/verify-case-export-stdio.mjs` 与 `git diff --check HEAD -- frontend scripts/verify-case-export-stdio.mjs` 均通过。

### 权限修复后的全量检查

- 在 `frontend` 再次执行 `node --test --test-concurrency=1 'scripts/test-*.mjs' 'tests/*.test.mjs'`，529/529 通过，0 跳过、取消或待办，耗时 113.7 秒，见 `node-after-modal.log`。除已在产物目录验证的构建清单外，对 `scripts/verify-*.mjs` 逐一执行 `node`，9/9 通过。
- `npm.cmd run type:check` 通过。以工作树基线 `d5e4e58c2d` 和未跟踪文件计算，`node_modules/.bin/eslint.cmd $files --max-warnings 0` 52 个文件通过，`node_modules/.bin/stylelint.cmd $style` 21 个文件通过。文件清单见 `changed-final.txt`，结果见 `final-check.log`。
- `node_modules/.bin/eslint.cmd . --ext .vue,.js,.jsx,.cjs,.mjs,.ts,.tsx,.cts,.mts -f json -o ../.build/full-frontend/eslint-final.json` 全仓退出 1。1554 个文件中有 159 个文件存在 249 处错误和 850 处警告。逐文件核对后均在本轮变更集外。
- `node_modules/.bin/stylelint.cmd "src/**/*.{vue,html,css,scss,less}" --formatter json --output-file ../.build/full-frontend/stylelint-final.json` 全仓退出 2。797 个文件中有 5 处错误、0 警告，分布于未修改的 `src/assets/style/management-review.less` 4 处和 `src/views/bug-management/components/basicInfo.vue` 1 处。若 CI 要求全仓零错误，仍会阻止通过。
