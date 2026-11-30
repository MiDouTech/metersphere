# T2 表头与命名字段（开发证据，2026-11-30）

## 契约与实现

- POST `/test-data-assets/uploads/preview`：multipart `file`、`headerMode=NONE|FIRST_ROW`。真实解析，不存储；返回 `format/tabularSchema/rowCount/items`，最多10条。items保留content并提供value别名、fields命名对象。
- POST `/uploads`、PUT `/{id}/uploads`：multipart新增headerMode，默认NONE。异步版本保留原文件；实际解析通过后记录resolved columns。
- PUT `/{id}`：现有save支持 `tabularSchema:{headerMode,columns:[{name,...}]}` 与expectedRevision，schema-only亦创建不可变版本；不传schema时沿用当前解释，内容编辑时重新推导列。
- GET `/{id}/records`：新增tabularSchema，items保留content/recordKey/used并加value、fields；首行模式仅投影隐藏表头，原文件和raw content不变。
- schema存version metadata_json，无169 DDL。历史无schema默认NONE，不静默丢首条。recordKey按原始值hash+原始重复序号，表头隐藏前仍计算序号，usage不串行。
- XLS/XLSX各sheet首行独立隐藏且必须一致；FIRST_ROW拒绝空/重复字段名、不齐行。NONE按最大列数兼容旧不齐数据。JSON对象以属性并集建立sourceKey，允许展示名修改而不丢属性值。
- TXT与CSV复用真实CSV解析，支持引号、中文逗号、换行、UTF-8 BOM和前导零；保留普通文本内部引号的旧行为。
- DataAssetPublicationService供HTTP与MCP复用，冻结snapshot保留raw content，新增tabularSchema和records命名对象；租约按冻结hash读取。隔离归档在records、resolve/publish及global lease拒绝消费，历史detail保留。

## 实际执行

- `javac @.build/governance-schema.args`：全部DataAsset业务类、controller与lease（独立scratch classes）通过。
- `javac @.build/governance-schema-tests.args` + `java -Xmx2g @.build/governance-schema-run.args`：43/43，无skip。包含Parser、Schema、Record、Service、ParseJob与真实MinIO3项；日志 `.build/governance-schema-test.log`。
- 本地真实MinIO独立19000实例health200，使用 `.build/usability-minio/manage.py`；验证30MiB原文件、100000行异步解析、BOM中文/001预览→异步上传→schema/命名records→原文件字节一致。
- `python .build/governance-schema-native.py --native-only`：独立MySQL13326，DataAssetRecordMySqlTests 1/1；日志 `.build/mysql-selftest/5994b5ca/native-suite.log`。验证100000行并发幂等、schema-only版本、历史NONE3条→FIRST_ROW2条、稳定key和已使用状态、元数据改名后schema延续；测试库在finally删除，进程已停止。
- `python .build/governance-execution-native.py --native-only`：GlobalDataExecutionMySqlTests 1/1；日志 `.build/mysql-selftest/c0530483/native-suite.log`。真实MyBatis publication→冻结→lease保留原raw金额20与named records金额20/schema，修改当前资产金额99不改变租约冻结版本；沿用权限撤销/组织隔离/活动引用删除保护断言。旧测试对snapshot整串查找99会随机命中UUID，已改精确JSON字段断言。
- 最后新增严格schema类型/原始重复表头校验及publication抽取后，定向schema+publication 8/8通过；日志 `.build/governance-schema-focused.log`。
- Maven V1发现新增MinIO用例167迁移路径依赖rootcwd；已改为上行findRoot定位，并切换cwd为`backend/services/agent-integration`运行真实MinIO 3/3通过，无skip；日志`.build/governance-minio-modulecwd.log`。
- `git diff --check`：通过。

## 范围与后续证据

以上为开发自测，不代替根任务的完整Maven、前端与浏览器端到端验证，也不宣称正式部署验收通过。新抽取publication service已scratch编译与定向测试通过；最终整仓编译/测试由根任务继续复核。Docker镜像构建按用户要求不执行。
