# 前端测试脚本检查 · 2026-12-18 开发记录

|需求|入口|前端实现|后端接口|数据与配置|验收|
|---|---|---|---|---|---|
|清理历史 ESLint 报错和冗余|frontend/scripts 与 frontend/tests|保留 SFC 编译、JSDOM 初始化顺序、异步夹具及断言|无后端改动|不调整规则、数据库或权限|定向 ESLint 和修改脚本的原有测试|

基线来自 .build/context-ui/eslint-final.json，两目录共 37 个文件有 228 个错误和 538 个警告。优先自动修复格式，再核对动态模块加载、并发次序、失败注入、异步回调与全局变量。遇到需要独立服务或构建产物的脚本单独说明验证范围。
## 定向验证

- 从 frontend 目录运行 `node_modules/.bin/eslint.cmd scripts tests --ext .mjs -f json -o ../.build/context-ui/lint-reuse.json`，74 文件，0 错误、0 警告。调整过的 37 个文件逐一核对，assert 方法调用由 835 增至 842，单文件均无减少。未修改规则。
- 对基线报错的 37 个文件运行 `node --test --test-concurrency=3` 加文件清单。247 项中通过 246 项，唯一失败的 verify-build-manifest.mjs 检出旧 dist 的 revision 为 msp-20261216-focus2，未通过原有的 40 位 Git SHA 校验。另以独立目录调用 write-build-manifest.mjs 和 verify-build-manifest.mjs，确认合法 SHA 及两项入口资源通过，缺失资源、非法版本和首页内容变化均拒绝。正式产物须在构建后运行 `node scripts/verify-build-manifest.mjs`。未修改旧 dist。
- 收紧测试依赖映射后再次对 test-asset-governance、test-asset-version-loading、test-business-evidence、test-business-reuse-records 四个脚本运行 ESLint 和 `node --test --test-concurrency=2`，21 项全部通过。运行期间个别 Vue 测试夹具仍有组件替身相关警告，未屏蔽这些警告。
- `git diff --check -- frontend/scripts frontend/tests` 通过。此处只记录脚本级验证，应用全量验证另行记录。按用户约定不执行镜像构建。