# 前端视图历史静态检查清理记录（开发草稿）

基线取自 `.build/context-ui/eslint-final.json` 和 `stylelint-final.json`。在 `frontend/src/views` 内共发现 2 个 ESLint 错误、1 个 Stylelint 错误和 198 条 ESLint 警告。本轮调整范围为阻塞检查的文件及其警告，其余历史警告分布在其他文件，保留待单独评估。未关闭规则或添加豁免注释。

| 需求 | 入口 | 实现 | 对应接口 | 数据与权限 | 验证 |
|---|---|---|---|---|---|
| 导入与业务代码分隔 | 接口管理的分享弹窗 | createShareModal.vue 插入空行 | /api/doc/share/add、原更新接口 | 无变化 | ESLint、Stylelint |
| 解决局部变量遮蔽 | 项目管理的文件详情 | fileDetailDrawer.vue 的 originalImageMediaType 形参更名为 extension | /file/preview/original | 原文件类型映射和兜底保持一致 | ESLint、Stylelint |
| 属性顺序 | 缺陷基本信息 | basicInfo.vue 中仅调整标签容器的下边距声明顺序 | 沿用原缺陷接口 | 不修改样式值或交互 | ESLint、Stylelint |

在 frontend 目录执行下列 PowerShell 命令，三项最终退出码均为 0。首次 Stylelint 复查指出下边距还应位于宽度前，已调整并复测。代码差异共增加 4 行、删除 3 行。无路由、后端、数据库或依赖变更。全量构建、类型检查和应用层验收由主任务统一记录。镜像构建按用户要求不执行。

```powershell
$files = @(
  'src/views/api-test/management/components/management/api/createShareModal.vue'
  'src/views/project-management/fileManagement/components/fileDetailDrawer.vue'
  'src/views/bug-management/components/basicInfo.vue'
)
.\node_modules\.bin\eslint.cmd --max-warnings 0 @files
.\node_modules\.bin\stylelint.cmd @files
git diff --check -- @files
```
