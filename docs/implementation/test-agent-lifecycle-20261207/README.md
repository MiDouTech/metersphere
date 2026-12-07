# 执行闭环交付证据索引

批准方案为上级目录的《测试Agent执行留痕与业务知识闭环-实现方案-v1.0-20261207.md》。本目录提交需求场景、实施和自测报告、最终代码文件哈希、逐场景运行观察及验证结果；历史中间版本、临时 PID/停止标记、机器专用浏览器脚本、技能备份和本地日志不纳入代码提交。

- `requirements-retest-plan.md`：先于修复确定的 27 组业务验收场景。
- `requirements-retest-report.md`：需求追踪、缺陷及修复、验证命令、前后端关系和未执行项。
- `requirements-final-test-results.json`：最新有效后端测试报告的汇总及各报告 SHA256。
- `requirements-validation-results.json`：后端、MCP、角色导航、构建、审查和运行边界。
- `requirements-run-evidence.jsonl`、`requirements-migration-run-evidence.json`：隔离测试运行身份和历史迁移观察。
- `browser-*.json`：浏览器复现、回归及 HTTP 观察；身份/Store/HTTP 适配为夹具，不冒充生产登录验收。
- `requirements-final-bundle-verification.json`：最终应用包、首页、迁移和关键 class 的哈希核对。
- `review-manifest-v9.json`、`review-results-final.json`：48 个代码/测试文件及独立技术复审；不冒充指定角色正式审查。

原始审查补丁不在仓库内重复存储代码；它保留在[MSP 审查草稿库](https://app.hifox.com/miduo/docs/cbc95fb8-c2e3-4702-b6f3-f901c5e26322)，SHA256 为 `17D58838DBB7DF1FC4E49D3F91B94749DFE7E833F7131725B7D67678901FDCBA`。[共享自测报告](https://app.hifox.com/miduo/docs/07fb68df-3f74-4b9b-a73b-4d87a765626b)保留原验证记录。文中 `.log` 和浏览器分轮 `.mjs` 文件属于本地执行证据，不是可直接在其他机器复用的测试入口；业务测试源码和浏览器夹具已随代码提交。

真实 MySQL 契约使用独立回环测试实例及随机 schema，具体前置条件见测试源码。未收到部署通知前不执行正式部署验收；Docker 镜像构建按用户要求不执行，CDS/Kafka 保持暂停。

本次提交与合并的明确放行授权见 `github-delivery.md`；历史审查快照中的“指定正式审查待进行”不被改写成“已经通过”。
