# 测试数据治理技能同步

此目录提供既有 `msp-business-asset-management` 技能的新增参考资料，不是新建同名完整技能包。平台代码负责强制准入、权限和消费限制；技能负责收集业务含义、判断是否值得提交并按能力发现后的真实协议操作。

将 `references/test-data-governance.md` 同步到已安装技能的 `references` 子目录，并在原 `SKILL.md` 的测试数据路由说明中加入：

> 处理测试数据前读取并执行 [测试数据治理契约](references/test-data-governance.md)，按后续可复用性、中文业务名称和结构化用途决定是否写入；缺少复用声明的历史数据只进入待确认治理，不用归档 DONE 代替复用资格。

测试数据分类说明应表达“后续测试可复用的输入、样本或引用”，不能将执行结果归档等同于测试数据。其余既有业务知识、公共配置、独立执行记录和运行闭环规则保留。

本次本地已安装技能路径为 `C:/Users/midoo/.codex/skills/msp-business-asset-management`，已同步参考并通过 `quick_validate.py`。本地修改仅说明该安装位置状态，不表示其他 Agent 安装或平台部署已更新。复用前仍须发现目标服务 schema；旧服务缺能力时明确待同步。

本次参考文件 SHA256：`FD706846A09B5F9DD7366F93198EC34B6A4EE0E1E0D83A9B61C42C18763A0460`。
