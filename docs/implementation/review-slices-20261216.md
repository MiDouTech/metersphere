# 两份候选审查差异 · 开发草稿

|工作项|入口|前端改动|后端与配置|拟校验|
|---|---|---|---|---|
|PR1 历史清理|旧测试计划脑图、关联抽屉等历史代码|依照 prune-20261216.md 的 17 个路径|无接口变更、无迁移|独立应用、白名单、行数和树一致性|
|PR2 用例资产 UI|测试资产 → 用例资产 → 项目目录|cases.vue、CaseAssetSync.vue、CaseAssetBatchActions.vue、featureCase.ts、asset-remediation.spec.ts|沿用 catalog/backfill 与目录同步接口，浏览器存储仅记录提醒关闭状态|独立应用、白名单、路由文案、相互独立性|

保留原有角色、组织、失败重试边界。PR2 不包含跨项目用例库改名及检索实现。独立应用校验不能代替按差异独立构建、自测与审查。
## 本机差异包与验证结果

基点为 `d5e4e58c2d5abc9d12ad0300d44f359e1f7e320b`。差异包位于独立工作树的 `.build/review-focus/`，不随 Git 提交。这里的 PR1 和 PR2 仅为候选分组，未创建远端 PR，未发起审查。

|文件|路径数|新增 / 删除行|SHA256|
|---|---:|---:|---|
|PR1.patch|17|1 / 6375|`a59ba2c8e5b26552be690108b18ad370f61b8bb3f9440564040d338a38ebfabd`|
|PR2.patch|5|681 / 361|`5e32a272f58d0bf2a81cd2005d7c7e3f13d0a73f3da12f0154eee2dc187a1fc3`|

- PR1.files.tsv、PR2.files.tsv 逐项列出新增行数、删除行数和路径。SHA256SUMS 覆盖两份 patch、两份清单和 verification.json。
- PR2 含尚未纳入真实索引的 CaseAssetSync.vue。页面和测试均沿用基点的“系统目录”，保留既有组织角色校验与历史记录，无新增服务。PR3 需在合入 PR2 后按新基点重新生成其余改动的差异。
- 在该工作树根目录执行 `python .build/review-focus/generate.py`。仅使用临时索引和单独对象库，每个 patch 均从基点通过 `git apply --cached --check --whitespace=error-all`、临时应用、Git 树及补丁字节回验和 `git diff --cached --check`。两个顺序合用均得到树 `89017d95886732b42a08b41df0ec805195ecb0ff`。生成前后实际索引 SHA256 一致。
- 重新运行会按当时源文件重新生成差异。任何字节变更后应重新核对范围、哈希、测试及审查结论。未对各个独立树进行编译、运行或容器验收；本次仅校验差异分组，不能将原整分支测试当成两份独立差异的测试。

## 独立前端校验

在独立工作树根执行 `python .build/review-focus/test.py`，脚本仅用于本机导出与校验，需要全新输出目录 slice1、slice2。使用 `git -c core.autocrlf=false archive --format=tar --output=.build/review-focus/base.tar HEAD frontend`，实际另附三个前端校验脚本引用的同一基点后端文件与 DML 目录。首次在 Windows 下应用差异时，自动 CRLF 转换导致内容字节校验不一致；重新导出后统一禁用行尾转换，未修改仓库设置。分别在两个独立源码目录执行下列步骤：

~~~powershell
$env:GIT_CEILING_DIRECTORIES = (Resolve-Path ..).Path
git -c core.autocrlf=false apply --no-index --check --whitespace=error-all ../PR1.patch
git -c core.autocrlf=false apply --no-index --whitespace=error-all ../PR1.patch
Set-Location frontend
$env:NODE_OPTIONS='--max-old-space-size=6144'
npm.cmd run type:check
node scripts/verify-api-contracts.mjs
node scripts/verify-permission-resource-coverage.mjs
node scripts/verify-route-tabs.mjs
~~~

第二份补丁改用 PR2.patch。在执行 npm 前逐个核验 frontend 的 Git blob 内容，再从临时目录的 frontend/node_modules 建立指向现有依赖的单向目录联接。未把工作树前端源码或其他补丁带入验证。另用 `node node_modules/eslint/bin/eslint.js` 检查每份补丁保留的五个改动文件，PR2 对其中三个 Vue 文件运行 `node node_modules/stylelint/bin/stylelint.js`。完整命令与文件清单见 test.py 与各自的 files.tsv。

|独立基点校验|类型检查|API 契约|权限资源|路由标签|ESLint|Stylelint|
|---|---|---|---|---|---|---|
|PR1|通过|通过|通过|通过|通过|不适用，仅删除 Vue 文件，保留的变更为 TypeScript|
|PR2|通过|通过|通过|通过|通过|通过|

2026-12-16 本机顺序执行 11 项命令，退出码均为 0。记录见 `.build/review-focus/summary.log` 及对应的 p1、p2 日志。执行后重新核对 SHA256SUMS，差异包未变。按本次分工未运行独立生产构建、容器和页面回归，也未发起独立审查。

## 独立生产构建和浏览器复核

两份差异单独执行 Vite 生产构建，分别 6 分 25 秒和 5 分 34 秒，退出码均为 0。构建中有现有 eval、模块分块和浏览器兼容数据过期警告。复核补丁 SHA256 未变。

- PR1 的基点测试在登录页超时两项。追踪记录显示 /api/is-login 返回空数组。初次尝试替换测试驱动时仍引用旧目录，结果相同。确认改用 slice2 的登录和项目上下文夹具后，对原 dist1 运行相同的目录导航和编辑两项断言，2 项通过。PR1 自带旧夹具仍有该限制。建议先审 PR2，或将其夹具修复独立提交，调整补丁后重新校验。
- PR2 对 dist2 运行同两项和新增的历史失败提醒、目录筛选显示两项，共 4 项通过。关闭提醒保留记录和重试入口，不删除历史数据。这里使用 Playwright 路由模拟响应，仅覆盖前端交互。真实后端导入证据见 portable-library-20261216.md。

在已导出的独立目录下复现。Python 脚本仅在本机忽略目录，使用回环静态服务器运行 Chromium。未部署。

~~~powershell
$env:NODE_OPTIONS='--max-old-space-size=6144'; $root=(Resolve-Path .build/review-focus).Path; $env:GIT_CEILING_DIRECTORIES=$root; foreach($i in 1,2){Set-Location "$root/slice$i/frontend"; node node_modules/vite/bin/vite.js build --config ./config/vite.config.prod.ts --outDir "$root/dist$i" > "$root/p$i-build.log" 2>&1; $c=$LASTEXITCODE; Write-Output "slice $i result $c"; if($c){Get-Content "$root/p$i-build.log" -Tail 7;exit $c}}
Set-Location $root
python browser-context.py 1
python browser.py 2
Get-FileHash PR*.patch
~~~
