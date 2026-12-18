# 跨目录复用回归可移植性 · 开发草稿

|需求|前端入口|实现|后端接口|数据与配置|验证|
|---|---|---|---|---|---|
|隔离环境复跑|测试资产 / 用例资产、测试用例 / 导入|quality-case-library.spec.ts|GET /case-asset/systems、POST /case-asset/case/page|显式指定本机环境、组织、项目、平台、模块和两个用例，不写死名称|两个隔离项目|
|跨目录复用与重复保护|从用例资产导入|同一测试连续两次独立导入，检查任务和目标副本|POST /case-asset/import/project、GET /case-asset/import/job/{jobId}/result|仅允许明确提供的两条专用样例、同源、仅导入、跳过冲突|来源目录不同，重复导入均跳过，目标副本 ID 保持一致|

使用预置的专用隔离样例。禁止访问外部地址或改写已有用例。缺少样例时跳过；已启用时缺少必需身份、项目、平台或模块配置则失败。项目需要导入权限，资产目录需要读取权限。平台下选取专用一级模块，仅有两条来源目录不同、名称不同的用例。首次可新增或跳过，第二次须全部跳过，不创建测试计划。
## 运行条件与验证记录

从仓库根目录运行。以下命令只用于已有的本机隔离样例，两组登录态分别保存在忽略目录中。其他隔离项目可替换所有变量。目标地址必须是显式端口的 HTTP 回环地址，测试限制请求同源，关闭登录态相关跟踪和录像。导入仅放行指定项目、两条源 ID、CASE_IDS、SKIP、IMPORT_ONLY 组合。测试会在目标项目保留任务及副本，不清除原始数据。

~~~powershell
Set-Location frontend
node_modules/.bin/eslint.cmd e2e/quality-case-library.spec.ts --max-warnings=0
$env:MS_QUALITY_ORG='100001'
foreach ($sandbox in 'live','owner') {
  $root="../.build/$sandbox"
  $env:PW_BASE_URL=if($sandbox -eq 'live'){'http://127.0.0.1:15176'}else{'http://127.0.0.1:15276'}
  $env:PW_STORAGE_STATE=(Resolve-Path "$root/state.json").Path
  $env:MS_QUALITY_PROJECT=Get-Content "$root/project"
  $env:MS_LIBRARY_PLATFORM=Get-Content "$root/lib-platform"
  $env:MS_LIBRARY_MODULE=Get-Content "$root/lib-module"
  $env:MS_LIBRARY_SOURCE_IDS=((Get-Content "$root/lib-acase","$root/lib-bcase") -join ',')
  node node_modules/@playwright/test/cli.js test e2e/quality-case-library.spec.ts --reporter=list --output="$root/portable-results"
  if ($LASTEXITCODE) { throw "隔离导入回归失败 $sandbox" }
}
~~~

两个隔离项目均使用已经存在的样例。首次执行已存在副本时只验证跳过和来源关系，不能视为验证全新项目首次创建。本轮不涉及产品代码、数据库、部署及额外权限变更。
最终文件验证通过。ESLint 零警告，live 1 项通过（13.6 秒），owner 1 项通过（14.8 秒）。

## 空项目首次导入补测

在 15276 专用环境通过组织项目接口单独创建空项目，查询该项目 functional_case 总数为 0。使用同一平台、模块和两条不同目录的来源用例，新增环境开关 MS_LIBRARY_EXPECT_NEW=1，强制第一次跳过数为 0。首轮新增两条，第二轮全部跳过，目标副本 ID 保持一致，两个任务 ID 不同。Chromium 1 项通过，26.7 秒。ESLint 零警告。保留本机样例，未操作业务环境。再次验证首次导入需另建空项目，已有项目可不设该开关复跑。

~~~powershell
# 在上方 owner 命令中，执行 Playwright 前替换以下变量。登录态和项目必须属于同一隔离实例。
$env:PW_STORAGE_STATE=(Resolve-Path "$root/fresh-state.json").Path
$env:MS_QUALITY_PROJECT=Get-Content "$root/fresh-project"
$env:MS_LIBRARY_EXPECT_NEW='1'
node node_modules/@playwright/test/cli.js test e2e/quality-case-library.spec.ts --reporter=list --output="$root/fresh-results"
~~~
