# 白盒 CI 自动取值开发记录（草稿）

|需求|前端入口|前端实现|后端接口|数据与配置|验证|
|---|---|---|---|---|---|
|共享 CI 作业自动取提交与构建标识|质量工程 / 白盒测试|Whitebox.vue 既有文件导入|POST /ai/whitebox|WhiteboxManifest.py 读取显式指定的环境变量组合，保持清单结构|本地 Git 临时仓库验证多种作业、提交变更与旧参数|
|无可信基线时停止|同上|既有独立核对|WhiteboxAnalyzer 核对提交与构建|缺值、全零、过短、与 HEAD 不一致、混用参数、缺报告均不生成正常清单|负向 CLI 测试及日志脱敏|

生成器仅使用构建作业已有文件读取权限，不上传、不更改检出。导入仍按项目读取及运行权限控制。CI 取值不替代服务端身份核验，现有页面人工导入仍需填写独立核对值。未接生产 CI。

本地运行 python -B scripts/test_quality_whitebox_manifest.py -v，11 项测试均通过。另执行 python -B backend/services/agent-integration/WhiteboxManifest.py --help 核对参数。真实流水线、页面导入及部署未在本改动中执行。
