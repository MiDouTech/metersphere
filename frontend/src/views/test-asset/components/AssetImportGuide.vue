<template>
  <a-button @click="visible = true">导入规范与模板</a-button>
  <a-modal
    v-model:visible="visible"
    :title="kind === 'business' ? '业务资产导入规范' : kind === 'data' ? '测试数据导入规范' : '公共配置导入规范'"
    :width="760"
    :footer="false"
  >
    <template v-if="kind === 'business'">
      <p
        >支持 Markdown（.md）和业务资产协议 JSON（.json），单文件不超过 1,500,000 字节。普通 CSV、TXT
        或数据数组请在“测试数据”上传。</p
      >
      <p
        >Markdown
        写业务流程与规则；上传后在编辑器核对标题、系统、模块、流程和分支再保存。旧格式仅保存隔离草稿，不会发布为当前知识。新知识请下载
        schema3 案例，人工确认规则并校验后发布。旧 JSON 包含 schemaVersion:
        "1.0"、title、scope、document、branches；文档格式为 markdown。所有示例分支都标为待确认，不能当作已验证事实。</p
      >
      <a-space wrap
        ><a-button @click="download('businessSchema2')">下载 schema3 知识案例</a-button
        ><a-button @click="download('businessMd')">下载 Markdown 案例</a-button
        ><a-button @click="download('businessJson')">下载 JSON 协议案例</a-button></a-space
      >
    </template>
    <template v-else-if="kind === 'data'">
      <p
        >支持 CSV、TXT、JSON、XLS、XLSX；单文件最多 30 MiB、100000
        行（含表头）。上传后先预览，再确认首行是否为表头；没有表头时不会丢掉第一条数据。</p
      >
      <p
        >CSV/TXT
        每行一条记录，英文或中文逗号分隔字段。含逗号、换行或双引号的字段使用英文双引号包裹，字段内的双引号写成两个双引号。编码为
        UTF-8，支持 BOM、LF 和 CRLF。</p
      >
      <p
        >表头须非空、不重复，各数据行字段数一致。JSON 推荐对象数组，字段名就是列名；Excel
        表头模式下每个工作表首行须一致，编号列请设为文本，保留 00300001 等前导零。</p
      >
      <p
        >下列 CSV/TXT 案例上传时选择“首行是表头”；JSON 案例自动使用属性名。example.invalid
        是格式演示地址，不可用作真实测试目标。</p
      >
      <a-space wrap
        ><a-button @click="download('dataCsv')">下载 CSV 案例</a-button
        ><a-button @click="download('dataTxt')">下载 TXT 案例</a-button
        ><a-button @click="download('dataJson')">下载 JSON 案例</a-button></a-space
      >
    </template>
    <template v-else>
      <p
        >批量导入为 UTF-8 JSON 数组，1–100 项，文件不超过 2 MiB。必填 name、systemKey、environmentKey、kind 和
        value；新建 expectedVersion 为 0。模板仅包含普通配置，不含真实密钥。</p
      >
      <p
        >敏感账号、密码和 Token
        应通过敏感配置表单录入；配置文档使用该配置编辑器的上传入口。提交失败时不保留部分批量写入。</p
      >
      <a-button @click="download('configurationJson')">下载批量配置案例</a-button>
    </template>
  </a-modal>
</template>

<script setup lang="ts">
  import { ref } from 'vue';

  import { downloadImportTemplate } from '@/utils/assetImportTemplates';

  defineProps<{ kind: 'business' | 'data' | 'configuration' }>();
  const visible = ref(false);
  const download = downloadImportTemplate;
</script>
