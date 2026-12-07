# 本次 GitHub 交付授权与范围

用户于 2026-12-07 在当前聊天明确要求：“提交代码至github，合并至chenqifen和main，提交上游PR”。针对 AGENTS.md 第 13 行指定审查关口，用户进一步明确选择：“本次以现有技术复审放行，执行提交合并和 PR”。

该授权仅放行本次交付，不将独立技术复审冒充左殇正式审查，也不修改项目长期审查制度。此前报告的 formalNamedReview=AWAITING 是放行前的真实历史状态；本次按用户明确豁免执行。没有上游 PR 合并或部署授权。

代码范围绑定 `review-manifest-v9.json`（48 个文件），SHA256 `DB038D6E82651B19E8F24945F0FC2685A448A975E2D6EA3F7B24B1F4623C2FA5`；原始补丁 SHA256 `17D58838DBB7DF1FC4E49D3F91B94749DFE7E833F7131725B7D67678901FDCBA`。提交额外包含本目录必要方案、测试结果及授权记录，不包含技能备份、机器专用临时脚本、PID/停止标记或本地日志。

提交前核实：自有 `main` 为 69a6c26312f448d197d8f4ad34d4c816365d3e06；自有 `chenqifen` 为 d72bd2a1de6f7f637ccea3a16bbcca6375a5d072，其代码树与自有 main 相同，多 9 个历史同步提交，合并须保留这些历史。上游 main 已包含独立 MCP 缺陷写入改动，与本次文件不重叠，不覆盖或回退。

V9 的后端 239 项、Node MCP 70 项、角色导航 4 项及构建证据见本目录报告；提交准备时 Node MCP 70 项、角色导航 4 项再次通过，暂存区差异检查通过。Docker 镜像按用户要求不构建；部署后的真实 Agent 全链路和容器健康检查仍未执行。
提交钩子补充检查：`npm --prefix frontend run lint-staged`、`npm --prefix frontend run type:check` 均退出 0，导航测试 4/4，fixture HTTP 适配 GET 参数过滤、POST 正文和安全错误分支补测通过。钩子导致 27 个文件原始字节变化，其中 23 个仅换行变化；另 4 个为 fixture http/permission/main/scope 的 lint 与格式修正。独立 implementation_review 窄复审 PASS，生产逻辑不变。V9 原始哈希保留为历史，最终源码以 `commit-source-binding.json` 中 Git blob 绑定（SHA-1 是仓库对象格式，不是旧原始补丁哈希）。
