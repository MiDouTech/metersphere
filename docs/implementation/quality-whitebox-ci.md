# Q09 白盒增量覆盖清单

本地工具 [WhiteboxManifest.py](../../backend/services/agent-integration/WhiteboxManifest.py) 从一次 Java 模块构建生成供白盒页面读取的 JSON。它只读取本地 Git 和构建产物，只新建指定输出文件，不上传、不执行构建、不修改检出分支。清单包含提交、构建编号、相对 Java 路径、行号、排除规则、文件摘要和可选测试计数，不保存源码或 XML 正文。

## 多仓库共享 CI 模板

将生成器放到 CI 共享工具目录，在每个仓库的干净检出根目录、JaCoCo 报告生成后运行同一命令。示例使用根 Maven 模块，子模块另加 `--module 相对路径`，每个模块用独立输出文件。

```sh
python -B "$CI_TOOLS/WhiteboxManifest.py" --ci gitlab-push --output "$MANIFEST_OUTPUT"
```

由模板指定比较策略，每次作业直接读取下表变量。无需逐仓库、逐提交维护 SHA。模板须保证变量与实际构建的提交和模块匹配。

|策略|基准提交|当前检出提交|构建标识|
|---|---|---|---|
|gitlab-push|CI_COMMIT_BEFORE_SHA|CI_COMMIT_SHA|CI_JOB_ID|
|gitlab-mr|CI_MERGE_REQUEST_DIFF_BASE_SHA|CI_COMMIT_SHA|CI_JOB_ID|
|jenkins|GIT_PREVIOUS_SUCCESSFUL_COMMIT|GIT_COMMIT|BUILD_TAG|
|env|BASE_SHA|TARGET_SHA|BUILD_ID|

Jenkins 策略比较上一次成功构建。若团队采用其他基线、一次构建检出多个仓库或构建标识不符合下方格式，使用 `--ci env`，由 CI 为当前仓库映射独立变量。首次构建没有基线、全零 SHA、浅检出缺对象、HEAD 不符时，作业应报告缺失原因并停止发布该清单。脚本不会推断上一提交，也不会联网拉取历史。禁止混用 `--ci` 与手动提交或构建参数。自动模式缺少 JaCoCo XML 时默认失败，已知采集失败需显式传入 `--failed-collection`。

以上仅自动生成构建产物。当前网页手工导入仍要求独立核对，见下文第 4 步。

## 手动指定比较范围

1. 使用有完整基准和目标提交对象的干净检出，切换到仓库根目录。一次作业只处理一个 Maven 模块。使用 Python 3.10+ 和本地 Git，脚本只依赖 Python 标准库。
2. 在该检出上完成测试与 JaCoCo XML 报告生成。使用独立的构建目录，禁止复用旧报告。构建结果应位于 Git 已忽略的目录或工作树之外。不要把源码变动加入忽略列表来绕过检查。
3. 将完整小写提交 ID、无敏感信息的构建编号及尚不存在的输出文件路径作为作业参数传入。以下 PowerShell 示例假定 CI 已提供这些变量。

```powershell
python -B backend/services/agent-integration/WhiteboxManifest.py `
  --base $env:BASE_SHA --target $env:TARGET_SHA --build $env:BUILD_ID `
  --module backend/services/agent-integration `
  --jacoco backend/services/agent-integration/target/site/jacoco/jacoco.xml `
  --output $env:MANIFEST_OUTPUT
if ($LASTEXITCODE -ne 0) { throw '白盒清单生成失败' }
```

4. 成功后将 JSON 和同一次构建的原始 XML 作为受控产物保存。由有权限的人员在“质量工程 → 白盒测试”填写独立核对的基准提交、目标提交和构建标识，选择清单及对应 XML。页面要求项目 AI 执行读取和运行权限。XML 换行转换或重新编码会改变摘要。
5. 导入后核对采集状态、排除清单和无法映射的行。批次覆盖不能用来认定单条功能用例已覆盖某个分支。

CI 必须自行保证构建和检出一致。JaCoCo XML 通常不包含 Git 提交号。工具将本次输入的 XML 字节摘要与提交及编号放在同一清单内，不能证明报告来自可信的 CI 身份，也无法发现同一目录中事先残留的另一份内容有效的报告。

## 参数与兼容性

| 参数 | 约束和行为 |
| --- | --- |
| `--base`、`--target` | 不同的完整 40 位或 64 位小写十六进制 Git 提交号。目标必须等于当前 HEAD。生成前后都检查 HEAD、暂存区、已跟踪变动和未跟踪文件。 |
| `--module` | 仓库相对目录，默认为根模块。仅分析其 `src/main/java`，不会把其他模块中的同名文件合并。必须有已跟踪 Java 源文件。 |
| `--build` | 1 至 100 个 ASCII 字母、数字、下划线、点、冒号或连字符。不要传入访问凭证或私密地址。 |
| `--jacoco` | 默认读取模块内的 `target/site/jacoco/jacoco.xml`。使用无 BOM 的 UTF-8 XML，最多 10,000,000 字节。摘要为原始字节的 SHA-256 小写十六进制。显式路径不存在时拒绝。 |
| `--exclude` | 可重复，例如 `--exclude 'shop/dto/**'` 或 `--exclude 'shop/Generated.java'`。先按参数顺序，再读取根 POM 中 JaCoCo 插件的 excludes。精确 Java 文件按源路径匹配，其他规则按相应 .class 路径匹配。星号匹配单个路径段，独立双星号可跨目录。每个变更文件记录首个匹配规则。未解析 Maven 属性、父 POM 和动态配置，请核对实际生效的排除范围。 |
| `--tests`、`--failed` | 必须成对提供，0 ≤ 失败数 ≤ 总数 ≤ 2,147,483,647。省略时汇总模块内 Surefire 的 `TEST-*.xml`，失败数含 failures 与 errors。未找到报告则省略两个字段。 |
| `--failed-collection` | 已知采集失败时显式标记，允许默认报告缺失。已有报告但缺少会话或可执行行时，同样标为采集失败。 |
| `--output` | 写入新文件，父目录须存在。不会覆盖旧清单。UTF-8 JSON 最多 2,000,000 字节。 |

旧任务可继续使用下列命令。省略目标时取当前 HEAD，基准也允许 `HEAD~N`，清单仍存储完整提交号。兼容模式下默认 XML 缺失时不写摘要，页面会显示缺少报告。新任务请显式提供目标 SHA 和 XML。

```sh
python backend/services/agent-integration/WhiteboxManifest.py \
  --module backend/services/agent-integration --base HEAD~1 --build ci-123 \
  --output whitebox.json
```

## 判定范围和失败处理

- 比较指定的两个提交树。Git 以 50% 相似度识别改名。纯改名、纯删除及权限位变化不增加目标行。移动时未被 Git 识别为改名的文件按新增处理。新增文件按目标文本行计数，修改文件取无上下文差异块的目标行号。空行和注释可能进入清单，由服务端再按 JaCoCo 行信息判断可执行性。
- Java 路径去掉模块和 `src/main/java/` 前缀。目录应与常规 Java 包声明相符。二进制文件、异常路径、大小写或 Unicode 规范化冲突、同一变更源文件重复映射及重复报告行会被拒绝。没有对应覆盖信息的文件由服务端列为无法映射。
- 最多 5,000 条变更行、1,000 个变更文件和 1,000 条排除规则。每份源码不超过 8,000,000 字节，读取的变更源文件新旧内容累计不超过 32,000,000 字节。Git 列表默认上限 2,000,000 字节，单个文本差异上限 16,000,000 字节。超限时请分模块或分批构建，不要截断清单。
- 命令失败时返回非零状态，诊断不回显源码、XML、完整路径或原始 Git 报错。检查检出状态、对象可用性、报告格式、数量和输出名。只使用退出状态为零的作业产物。

## 本地定向测试

```sh
python -B scripts/test_quality_whitebox_manifest.py -v
```

测试在临时目录创建独立 Git 仓库，覆盖 SHA-1 和 SHA-256、工作树污染、变更行、改名、中文文件名、模块隔离、POM、Surefire、摘要、上限、报告歧义及拒绝覆盖。测试需要 Git 支持 `git init --object-format=sha256`，不需要连接远端。
