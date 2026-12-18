# 前端发布验证 · 开发追踪草稿

|需求|前端入口|实现|后端接口|数据与配置|验证|
|---|---|---|---|---|---|
|本机验收配置消除 lint 错误|frontend/config/vite.config.acceptance.ts|只调整导入顺序、换行与排版|本机 18085 的 /front、/api、/auth、/base-display 代理|保留 15177 回环地址、强制端口与重写规则|ESLint 零警告及 Vite 配置加载|
|闭环与生命周期夹具消除 lint 错误|frontend/e2e/closure-fixture 和 lifecycle-fixture 的 vite.config.mjs|保留运行记录与复用记录组件、别名及代理|/backend 转发本机 18357、18347|保留 18358、18348 回环地址，测试隔离及权限不变|定向 ESLint，核对配置前后解析结果|
|前端浏览器回归|质量工作台、资产、权限、MCP、运行与导出等|复用 12 月 17 日隔离运行方式|独立 context.jar 与已有本机 live 应用|仅本机夹具与专用依赖，单 worker，不访问外站|生产构建与资源清单，58 项浏览器场景，临时应用就绪检查|

启动前已核对分支和 `.build/context-ui/eslint-final.json`。本轮职责范围是前端根目录、配置和 e2e 等，排除 src、scripts、tests。基线 3 个文件共 5 个错误、13 个警告，涉及导入排序、导入后空行与 Prettier 排版。保留现有测试断言与检查规则，禁止改写用户环境和在此阶段部署。

## 定向结果

在 `frontend` 对上述三个文件执行 `node_modules/.bin/eslint.cmd $files --fix --max-warnings 0`，再执行 `node_modules/.bin/eslint.cmd $files --max-warnings 0` 和 `git diff --check -- $files`，均退出 0。仅修改三份 Vite 配置，未改变规则或用例。

运行 `node ../.build/release-ui/check-config.mjs` 比较格式化前后的 TypeScript 语法树，忽略纯排版符号与导入声明先后顺序。再用 Vite 的 `loadConfigFromFile` 逐个加载配置，核对本机地址、端口、strictPort、代理目标及重写、两个夹具根目录和路径别名，3/3 通过。此检查没有向代理发送请求。

## 本机隔离范围

生产构建和浏览器按序执行，浏览器为单 worker、零自动重试。只允许本机网络，关闭跟踪、截图和录像。运行前已核对 12 月 17 日交付的两份制品。

- `context-1217.jar` 的 SHA256 为 `03E4BE36F0A449012085B9B67EF266E0C0C7B62BC3ECEEE3F3362DFE7C5427D7`。
- `midoo-metersphere-mcp-0.11.0.tgz` 的 SHA256 为 `00E5B175CB48D030F46D00202D3E97D7C3C637A7D2145781207DEFA3C15C3791`。逐文件比对已解包的本机安装目录，158 个文件内容完全一致，目录内无多余文件。使用本机已有依赖，未访问网络安装服务。

## 生产构建

在 `frontend` 中使用 `NODE_OPTIONS=--max-old-space-size=6144`，将 `GOMAXPROCS`、`RAYON_NUM_THREADS` 和 `UV_THREADPOOL_SIZE` 设为 2。执行 `node --v8-pool-size=2 --trace-gc --trace-gc-ignore-scavenger node_modules/vite/bin/vite.js build --config ./config/vite.config.prod.ts --outDir ../.build/release-ui/dist`，退出 0，共转换 6871 个模块，Vite 日志耗时 17 分 38 秒。既有 Browserslist、eval、混合导入和大分块警告仍可见。生成器对两个自动导入文件仅改动换行符，逐字节比对正文后恢复原换行。

用 `scripts/write-build-manifest.mjs` 的默认导出为本次真实产物生成清单。版本号为 `git rev-parse HEAD` 的 40 位基线 `d5e4e58c2d5abc9d12ad0300d44f359e1f7e320b`，分支改动尚未提交。进入 `.build/release-ui`，保持 `GITHUB_SHA` 与该基线相同，执行 `node ../../frontend/scripts/verify-build-manifest.mjs`，校验入口哈希、版本和 6 个引用资源，退出 0。日志见本机 `build.log`、`manifest.log` 与 `result.log`。

## 浏览器验证

沿用 12 月 17 日隔离脚本与本次静态产物，工作目录为 `frontend`。执行 `node node_modules/@playwright/test/cli.js test -c ../.build/release-ui/playwright.config.cjs --output <隔离输出目录> <场景文件>`，使用对应本机端口及项目夹具。登录、策略及带登录态的文件使用各自专用配置。环境脚本和运行日志仅保存在本机 `.build/release-ui`。

- 资产修复、治理及信息架构的本地响应夹具 20/20，耗时 1.6 分钟。
- live 独立项目 11/11，耗时 1.4 分钟。包含知识校验、跨项目用例复用、计划登记、运行记录、白盒结果和 Apifox 本机模拟执行。无外部 Apifox 项目调用。
- execution-flow 组件夹具 6/6，耗时 25.6 秒。
- 独立后端下 JTL 和数据复用 3/3，耗时 18.8 秒。导出与恢复 1/1，耗时 45.8 秒。缺陷交接 1/1，耗时 26.5 秒。MCP 用例库、评审、个人执行、导航等 7/7，耗时约 1 分钟。
- 策略授权 9/9，耗时 39 秒。将 `frontend/e2e/quality-policy.spec.ts` 与 `.build/release-ui/policy.local.spec.ts` 逐行核对，仅调整本机 Playwright 依赖路径及三处 MySQL 客户端调用，保留原 SQL 和断言。使用专用 MySQL 13679，未验证 Docker 命令本身。

合计 58/58，含 49 个仓库场景和 9 个策略授权等价场景，首次全部通过，无跳过。另有登录准备 1 项通过，未并入总数。测试前后 `http://127.0.0.1:17672/actuator/health/readiness` 均返回 UP。运行结束后核对进程归属，关闭本次临时 Java、Redis、MinIO 和 MySQL 实例，检查专用端口均无监听。原有 live 和 owner 实例未停止。

固定访问外站的 `msp-live-acceptance-20261027` 与 `msp-weekly-regression-20261028` 未执行。未验证部署后的真实业务站点和容器运行状态。Docker 镜像构建按用户要求不执行。全仓类型、lint 与 Node 测试由主任务单独记录。此轮没有部署和提交。
