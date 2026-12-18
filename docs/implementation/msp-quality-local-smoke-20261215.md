# MSP 质量工作台本机验证 · 2026-12-15

独立分支 codex/msp-quality-rebuild-20261215。复用前一轮构建产物，本轮未改业务代码。仅供本机开发验证，不是部署环境。

## 体验

[登录隔离实例](http://127.0.0.1:15176/#/login/admin)，选择 MSP 质量工程体验，在[质量工作台](http://127.0.0.1:15176/#/quality/overview?orgId=100001&pId=1783797843283173376)选择「会员导出核对 · 隔离验证」。切换计划快照，比较执行前后的统计。快照按保存时间倒序排列。

在「证据分析 → 导出一致性」输入列名 id。从工作树的 .build/live/samples 选择 reference.csv 和 missing.csv，再用 fixed.csv 替换实际文件。

## 实测范围

| 路径 | 结果 |
| --- | --- |
| 本地回环进程 | 生产前端、Java 应用、MySQL 8、Redis、MinIO 已启动。空库执行 217 份迁移到 3.7.2.193。应用 health 和 readiness 均 UP |
| 登录及项目 | Chrome 真实登录，使用 /organization/project/add 创建隔离项目。仅在本次新库开启项目已有的本地管理员入口 |
| 计划准备 | /test-plan/add 对缺少关联评审设置的请求返回 400。按当前协议提供评审设置及请求号后成功。通过 /functional/case/add 新建两条用例并关联计划 |
| Overview.vue、PlanSummary.vue | 读取 /execution-runs 和 /ai/quality/plans，保存执行前快照。2 条未执行 |
| Evidence.vue | /ai/quality/evidence 识别漏导的 001，保留编号 1。补齐后集合一致。两次均无额外或重复编号 |
| 结果登记 | 本地测试脚本断言通过后分别调用 /test-plan/functional/case/run，两次均返回 HTTP 200、业务码 100200。页面自身不自动回写 |
| 快照回读 | /ai/quality/plans/snapshots 重新保存并读取，页面显示 2/2 通过。MySQL 回查保留两份快照，分别为 2 条 PENDING 和 2 条 SUCCESS |
| 其他入口 | 个人交接、白盒、小程序、业务占用四页及初始读取 HTTP 200。未操作实际任务。JMeter 页面加载了本机离线 SleepTest 的 10 条真实样本 |

## 验证记录

本机运行文件在 .build/live，仅留本机，请勿分享整个目录。应用首次因缺少 JMeter 配置退出，准备独立的 5.6.3 目录后重启成功。前端端口 15176，后端 18182，健康检查 17172。未注册开机启动。

执行过 node .build/live/login.cjs、node .build/live/plan.cjs、node .build/live/walk.cjs 和 git diff --check。扩展验证第一次过早点击选择器，等列表加载后重跑成功。脚本绑定本机测试项目，防止重复写入。浏览器用例使用独立登录态。复测命令如下。

```powershell
Invoke-RestMethod http://127.0.0.1:17172/actuator/health/readiness
Invoke-RestMethod http://127.0.0.1:17172/actuator/health
node .build/live/login.cjs
$env:MS_QUALITY_PROJECT=Get-Content .build/live/project
$env:MS_QUALITY_ORG='100001'
$env:PW_STORAGE_STATE=(Resolve-Path .build/live/state.json).Path
$env:PW_BASE_URL='http://127.0.0.1:15176'
Push-Location frontend
node_modules/.bin/playwright.cmd test e2e/quality-workspace.spec.ts --reporter=list --output=../.build/live/test-results
Pop-Location
```

Playwright 1 项通过。证据文件有 test.log、e2e.log、walk.log、verified.png、missing.png、fixed.png 和 jmeter.png。

按要求未构建 Docker 镜像。本机无 Docker，未验证容器启动和健康检查，复验命令见[原开发记录](msp-quality-rebuild-20261215.md)。未启动 Kafka 或修改 CDS。异步导出、外部项目、真机、性能负载和生产部署未验收。两条用例的通过率不代表全系统。
