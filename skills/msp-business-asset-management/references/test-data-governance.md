# 测试数据准入与复用

版本：v0.1，2026-12-11。对应测试数据治理改造；文档存在不代表服务端已部署。先发现站点当前工具schema，再使用下列能力。没有新字段时，不把旧请求成功当成新规则已生效。

## 什么值得沉淀

测试数据必须有明确的后续测试用途和使用方式。仅本轮使用的业务ID、日志、结果、证据或已经清理的对象保留在独立执行复用记录中，不为完成归档而创建数据资产。使用过一次不等于不可复用；可反复使用的边界样本仍可保留。

名称用中文说明内容或用途，例如“活动查询边界测试数据”。技术ID只用于来源追踪。说明包含哪些对象、适用环境、后续用途、使用步骤和限制。不要将真实账号密码、Token、认证头或含秘密的URL放入说明或测试数据；秘密使用公共配置引用。

## 执行归档产生的数据

仅在发现`metersphere.functional.archive.data`支持`dataset`后使用以下模板。尖括号内容必须换成已观察到的真实值；此模板不能原样提交，不能编造业务对象。

```json
{
  "projectId": "<授权项目ID>",
  "archiveId": "<本轮已获取的归档ID>",
  "dataset": {
    "name": "活动查询测试数据",
    "summary": "用于后续查询图文活动及检查详情展示的样本",
    "purpose": "验证活动查询和详情展示",
    "environmentRef": "<授权测试环境标识>",
    "usageInstructions": "先只读确认活动仍存在、日期和状态适用，再执行对应查询用例",
    "records": [{
      "recordKey": "image-activity",
      "name": "图文活动查询样本",
      "sourceObjectId": "<真实活动ID>",
      "reusePurpose": "查询图文活动详情",
      "reuseConditions": "仅限授权测试环境，只读查询；不得根据历史ID修改活动或发奖",
      "cleanupStatus": "RETAINED",
      "values": {"activityId": "<真实活动ID>"}
    }]
  }
}
```

每次1～500条，脱敏后的归档声明不超过1MiB。数据集及每条记录的名称均使用2～100字符的中文业务名称；`environmentRef`不超过128字符，其他用途说明不超过2000字符。每条记录提供独立名称、来源、用途、复用条件、保留状态和非空values。`recordKey`在数据集内唯一。保留状态为`RETAINED/CLEANED/UNKNOWN`；有明确失效时间时提供UTC格式`validUntil`。不自报`VERIFIED`：声明不代表独立核验。

旧records-only请求进入`PENDING_CONFIRMATION`，不会自动生成可复用数据集。`archive.retry`只重试归档，不补齐数据资格。无数据时不调用archive.data，不创建空资产。

## 资格、归档与使用状态分开

| 状态 | 含义与下一步 |
| --- | --- |
| REUSABLE | 资格声明齐全；使用前仍核对对象存在、环境、权限、期限和状态 |
| PENDING_CONFIRMATION | 信息不足，不能作为新执行的数据依据；补齐后回读确认 |
| UNAVAILABLE | 已停用、已清理或已知不可用；不得继续消费 |
| EXPIRED | 期限已过；重新核对并保存新版本后再使用 |

归档`state=DONE`不等于数据`admissionStatus=REUSABLE`；“已使用/未使用”也不等于可用/不可用。归档get返回的`dataAdmission`仅是准入摘要，不包含原始values。

## 数据资产治理与纠正

发现`metersphere.data_asset.manage`的`admissionStatus`筛选和`reuse_preview`后：

1. 默认查询REUSABLE；整理历史数据时显式查PENDING_CONFIRMATION或ALL，不把默认列表为空解释为历史数据不存在。
2. `action=reuse_preview`传`ids`（1～100个），只读查看缺项和建议。不得把预览当成已修改；不得自动删除历史数据或清理外部业务对象。
3. 对已有资产，先detail/content读取当前`revision`和完整内容，再用`action=update`、稳定`requestId`及`data.expectedRevision`保存新版本。只改说明不覆盖原内容；遇到版本冲突先回读，不强行覆盖。
4. `data.reuse`包含`purpose/usageInstructions/environmentRef/reuseConditions/cleanupStatus`，可选`status=ACTIVE或DISABLED`及UTC格式`validUntil`。中文业务名称放`data.name`，包含内容放`data.description`。
5. 原归档尚无datasetId时，不通过修改归档历史或重试冒充确认。有明确用途且保有真实来源时，按当前数据新增权限另建数据资产（`action=create`，`data`含name/description/format/content/reuse）；保留来源对象引用，稳定requestId防止重复。缺少真实值或权限时保留待确认，不补造。
6. 保存后回读detail及固定版本content，核对名称、用途、复用条件及admissionStatus。若服务端不返回或没有保存新字段，报告能力未部署，不声称治理成功。

另建数据资产的请求形状如下。`sourceProjectId`是必填授权上下文；`format=JSON`时`data.content`直接传对象或数组，不把它JSON.stringify成字符串。示例中的尖括号仍须替换为实际来源值。

```json
{
  "sourceProjectId": "<授权项目ID>",
  "action": "create",
  "requestId": "<本次创建的稳定请求标识>",
  "data": {
    "name": "活动查询测试数据",
    "description": "已保留的活动查询样本，来源及限制见数据记录",
    "format": "JSON",
    "content": [{"活动编号": "<真实活动ID>", "来源归档": "<真实归档ID>"}],
    "reuse": {
      "purpose": "验证活动查询和详情展示",
      "usageInstructions": "先只读确认活动存在及状态适用，再执行查询",
      "environmentRef": "<授权测试环境标识>",
      "reuseConditions": "仅限授权测试环境只读操作，不修改活动或发奖",
      "cleanupStatus": "RETAINED",
      "status": "ACTIVE"
    }
  }
}
```

输入型测试夹具（例如边界CSV、空文件上传样本）可通过数据资产入口维护，不强行伪造业务系统对象ID；是否有价值取决于明确的后续用途。自动执行归档仍只发布通过准入的实际记录，不创建空归档数据集。归档数据含有效期时，资产按最早记录期限保守限制；复用剩余有效子集须保存新版本并重新确认。

组织级数据的sourceProjectId只选授权上下文，不代表数据只属于该项目。使用现有Token关联的当前用户角色、项目白名单和资源归属，不追加Token Scope。数据复制、发布及任务引用仍受现有权限和资格限制。平台未连接业务系统时，不宣称已自动验证对象存在。
