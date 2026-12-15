<!-- eslint-disable prefer-destructuring -->
<template>
  <div class="h-full">
    <a-tabs
      v-if="showType === 'list'"
      v-model:active-key="caseViewTab"
      class="case-view-tabs no-content mb-[8px]"
      @change="handleCaseViewTabChange"
    >
      <a-tab-pane v-if="canShowCaseListTab" key="list" :title="t('caseManagement.featureCase.caseListTab')" />
      <a-tab-pane v-if="canShowCaseDetailTab" key="detail" :title="detailTabTitle" :disabled="!activeDetailId" />
    </a-tabs>
    <div
      v-show="(caseViewTab === 'list' && canShowCaseListTab) || showType === 'minder'"
      class="h-full"
      :class="{ 'h-[calc(100%-46px)]': showType === 'list' }"
    >
      <keep-alive :include="[CacheTabTypeEnum.CASE_MANAGEMENT_TABLE_FILTER]">
        <MsCacheWrapper
          v-if="showType === 'list'"
          :key="CacheTabTypeEnum.CASE_MANAGEMENT_TABLE_FILTER"
          :cache-name="CacheTabTypeEnum.CASE_MANAGEMENT_TABLE_FILTER"
        >
          <!-- 用例表开始 -->
          <MsAdvanceFilter
            ref="msAdvanceFilterRef"
            v-model:keyword="keyword"
            :view-type="ViewTypeEnum.FUNCTIONAL_CASE"
            :filter-config-list="filterConfigList"
            :custom-fields-config-list="searchCustomFields"
            :search-placeholder="t('caseManagement.featureCase.searchPlaceholder')"
            :count="modulesCount[props.activeFolder] || 0"
            :name="moduleNamePath"
            :view-name="viewName"
            @keyword-search="fetchData"
            @adv-search="handleAdvSearch"
            @refresh="fetchData()"
          >
            <template #left>
              <div class="flex min-w-0 max-w-full flex-wrap items-center gap-y-2">
                <ExportHistoryDrawer :project-id="currentProjectId" />
                <a-button
                  v-if="hasAllPermission(['FUNCTIONAL_CASE:READ', 'PROJECT_TEST_PLAN:READ+ASSOCIATION'])"
                  class="ml-[12px]"
                  :loading="caseSyncLoading"
                  @click="handleSyncProjectCases"
                >
                  {{ t('caseManagement.featureCase.syncStatus') }}
                </a-button>
                <a-space v-if="caseSyncJob" class="ml-2" wrap>
                  <span>同步进度：{{ syncProgress }} · {{ syncStateLabel }}</span>
                  <a-button v-if="caseSyncLoading" size="mini" @click="cancelSyncJob">停止后续计划同步</a-button>
                  <a-button
                    v-if="['PARTIAL_FAILED', 'CANCELLED'].includes(caseSyncJob.state)"
                    size="mini"
                    @click="retrySyncJob"
                  >
                    重试未完成项
                  </a-button>
                  <a-tooltip
                    v-if="caseSyncJob.failures.length"
                    :content="
                      caseSyncJob.failures
                        .map((item) => `计划 ${item.planId}：同步失败，参考号 ${item.traceId}`)
                        .join('；')
                    "
                  >
                    <span class="text-[rgb(var(--danger-6))]">{{ caseSyncJob.failures.length }} 项失败</span>
                  </a-tooltip>
                </a-space>
                <MsAiButton
                  v-if="aiStore.aiSourceNameList.length > 0"
                  class="ml-[12px]"
                  :text="t('settings.navbar.ai')"
                  @click="openAI"
                />
              </div>
            </template>
            <template #right>
              <a-radio-group
                v-model:model-value="showType"
                type="button"
                size="small"
                class="list-show-type"
                @change="handleShowTypeChange"
              >
                <a-radio value="list" class="show-type-icon !m-[2px]">
                  <MsIcon :size="14" type="icon-icon_view-list_outlined" />
                </a-radio>
                <a-radio value="minder" class="show-type-icon !m-[2px]">
                  <MsIcon :size="14" type="icon-icon_mindnote_outlined" />
                </a-radio>
              </a-radio-group>
            </template>
          </MsAdvanceFilter>
          <div class="case-list-overview">
            <div class="case-list-overview-item">
              <span class="case-list-overview-label">{{ t('caseManagement.featureCase.personalProgress') }}：</span>
              <div v-if="pageCasePersonalProgress.total" class="case-progress-item">
                <span>{{ pageCasePersonalProgress.executed }}/{{ pageCasePersonalProgress.total }}</span>
                <div
                  class="case-personal-progress"
                  :aria-label="`${t('caseManagement.featureCase.personalProgress')} ${
                    pageCasePersonalProgress.executed
                  }/${pageCasePersonalProgress.total}`"
                >
                  <a-tooltip
                    v-for="segment in buildPersonalProgressSegments(pageCasePersonalProgress)"
                    :key="segment.key"
                    :content="segment.tooltip"
                    position="top"
                  >
                    <div
                      class="case-personal-progress-segment"
                      :class="segment.className"
                      :style="{ width: `${segment.rate}%` }"
                      :aria-label="segment.tooltip"
                    ></div>
                  </a-tooltip>
                </div>
              </div>
              <span v-else class="text-[var(--color-text-4)]">-</span>
            </div>
            <div class="case-list-overview-item">
              <span class="case-list-overview-label">{{ t('caseManagement.featureCase.testPlanSummary') }}：</span>
              <div v-if="selectedOverviewPlan" class="case-list-overview-content">
                <div class="case-progress-item">
                  <div class="case-overview-plan-picker">
                    <span class="case-overview-plan-sizer" aria-hidden="true">{{
                      formatOverviewTitle(selectedOverviewPlan.name, selectedOverviewPlan.num, selectedOverviewPlan.id)
                    }}</span>
                    <a-select
                      v-model="selectedOverviewPlanId"
                      class="case-overview-plan-select"
                      :aria-label="t('caseManagement.featureCase.testPlanSummary')"
                      :title="
                        formatOverviewTitle(
                          selectedOverviewPlan.name,
                          selectedOverviewPlan.num,
                          selectedOverviewPlan.id
                        )
                      "
                      :options="
                        pageCaseTestPlans.map((plan) => ({
                          value: plan.id,
                          label: formatOverviewTitle(plan.name, plan.num, plan.id),
                        }))
                      "
                      :allow-search="true"
                      :allow-clear="false"
                      size="small"
                    />
                  </div>
                  <a-tooltip :content="formatPlanProgressTooltip(selectedOverviewPlan)" position="top">
                    <div
                      class="case-plan-progress"
                      role="progressbar"
                      :aria-valuenow="normalizeRate(selectedOverviewPlan.rate)"
                      :aria-valuemin="0"
                      :aria-valuemax="100"
                      :aria-label="formatPlanProgressTooltip(selectedOverviewPlan)"
                    >
                      <div
                        class="case-plan-progress-fill"
                        :style="{ width: `${normalizeRate(selectedOverviewPlan.rate)}%` }"
                      ></div>
                    </div>
                  </a-tooltip>
                  <span class="case-progress-percent">{{ normalizeRate(selectedOverviewPlan.rate) }}%</span>
                </div>
              </div>
              <span v-else class="text-[var(--color-text-4)]">-</span>
            </div>
          </div>
          <ms-base-table
            v-bind="propsRes"
            ref="tableRef"
            class="msp-polished-table case-list-compact mt-[8px]"
            batch-action-placement="top"
            always-show-selected-count
            filter-icon-align-left
            :action-config="tableBatchActions"
            show-select-all-after-export
            :not-show-table-filter="isAdvancedSearchMode"
            v-on="tableEventHandlers"
            @batch-action="handleTableBatch"
            @change="changeHandler"
            @filter-change="handleTableFilterChange"
          >
            <template #batch-leading>
              <div class="case-primary-actions">
                <a-button
                  v-permission="['FUNCTIONAL_CASE:READ+ADD']"
                  class="mr-[12px]"
                  type="primary"
                  @click="caseDetail"
                >
                  {{ t('common.newCreate') }}
                </a-button>
                <ImportCase
                  ref="importCaseRef"
                  :active-folder="props.activeFolder"
                  @init-modules="emit('initModules')"
                  @confirm-import="confirmImport"
                />
              </div>
            </template>
            <template #num="{ record }">
              <div class="flex items-center gap-[8px]">
                <MsAiTag v-if="record.aiCreate" />
                <span
                  type="text"
                  class="one-line-text cursor-pointer px-0 text-[rgb(var(--primary-5))]"
                  @click.stop="handleCellClick(record)"
                >
                  {{ record.num }}
                </span>
              </div>
            </template>
            <template #name="{ record }">
              <div
                class="one-line-text cursor-pointer text-[rgb(var(--primary-5))]"
                @click.stop="handleCellClick(record)"
              >
                {{ record.name }}
              </div>
            </template>
            <template #caseLevel="{ record }">
              <a-select
                v-model:model-value="record.caseLevel"
                :placeholder="t('common.pleaseSelect')"
                class="inline-edit-select w-full"
                :disabled="!hasCaseUpdatePermission"
                @click.stop
                @change="() => handleStatusChange(record)"
              >
                <template #label>
                  <span class="text-[var(--color-text-2)]">
                    <caseLevel :case-level="record.caseLevel" />
                  </span>
                </template>
                <a-option v-for="item of caseLevelList" :key="item.value" :value="item.value">
                  <caseLevel :case-level="item.text" />
                </a-option>
              </a-select>
            </template>
            <!-- 用例等级 -->
            <template #[FilterSlotNameEnum.CASE_MANAGEMENT_CASE_LEVEL]="{ filterContent }">
              <caseLevel :case-level="filterContent.text" />
            </template>
            <!-- 执行结果 -->
            <template #[FilterSlotNameEnum.CASE_MANAGEMENT_EXECUTE_RESULT]="{ filterContent }">
              <ExecuteStatusTag :execute-result="filterContent.value" />
            </template>
            <!-- 评审结果 -->
            <template #reviewStatus="{ record }">
              <MsIcon
                :type="statusIconMap[record.reviewStatus]?.icon || ''"
                class="mr-1"
                :class="[statusIconMap[record.reviewStatus].color]"
              ></MsIcon>
              <span>{{ statusIconMap[record.reviewStatus]?.statusText || '' }} </span>
            </template>
            <template #lastExecuteResult="{ record }">
              <a-tag v-if="record.statusSource === 'MANUAL_ADJUSTMENT'" size="small" color="orange">手动调整</a-tag>
              <a-select
                v-model:model-value="record.lastExecuteResult"
                class="inline-edit-select w-full"
                allow-clear
                :disabled="!hasCaseUpdatePermission"
                :loading="inlineSaving[`${record.id}:result`]"
                @click.stop
                @focus="rememberInlineValue(record, 'lastExecuteResult')"
                @change="(value) => updateExecuteResult(record, value as string | undefined)"
              >
                <template #label>
                  <ExecuteStatusTag v-if="record.lastExecuteResult" :execute-result="record.lastExecuteResult" />
                  <span v-else>-</span>
                </template>
                <a-option v-for="item in executeResultOptions" :key="item.value" :value="item.value">
                  <ExecuteStatusTag :execute-result="item.value as LastExecuteResults" />
                </a-option>
              </a-select>
            </template>
            <template #lastExecuteTime="{ record }">
              <span>{{ formatTime(record.lastExecuteTime) }}</span>
            </template>
            <template #executeUserName="{ record }">
              <a-select
                v-model:model-value="record.executeUser"
                class="inline-edit-select w-full"
                allow-clear
                allow-search
                :disabled="!hasCaseUpdatePermission"
                :loading="executorOptionsLoading || inlineSaving[`${record.id}:executor`]"
                @click.stop
                @focus="rememberInlineValue(record, 'executeUser')"
                @change="(value) => updateExecutor(record, value as string | undefined)"
              >
                <template #label>{{ record.executeUserName || '-' }}</template>
                <a-option v-for="item in executorOptions" :key="item.value" :value="item.value">
                  {{ item.label }}
                </a-option>
              </a-select>
            </template>
            <template #lastExecuteUserName="{ record }">
              <span>{{ record.lastExecuteUserName || '-' }}</span>
            </template>
            <template #moduleId="{ record }">
              <a-tree-select
                v-if="record.showModuleTree"
                v-model:model-value="record.moduleId"
                dropdown-class-name="tree-dropdown"
                class="param-input w-full"
                :data="caseTreeData"
                :allow-search="true"
                :field-names="{
                  title: 'name',
                  key: 'id',
                  children: 'children',
                }"
                :filter-tree-node="filterTreeNode"
                :tree-props="{
                  virtualListProps: {
                    height: 200,
                  },
                }"
                @click.stop
                @change="(value) => handleChangeModule(record, value)"
              >
                <template #tree-slot-title="node">
                  <a-tooltip :content="`${node.name}`" position="tl">
                    <div class="one-line-text max-w-[200px]">{{ node.name }}</div>
                  </a-tooltip>
                </template>
              </a-tree-select>
              <a-tooltip v-else :content="getModules(record.moduleId)" position="top">
                <span class="one-line-text inline-block" @click.stop="record.showModuleTree = true">
                  {{ getModules(record.moduleId) }}
                </span>
              </a-tooltip>
            </template>
            <template #createUserName="{ record }">
              <a-tooltip :content="`${record.createUserName}`" position="tl">
                <div class="one-line-text">{{ record.createUserName }}</div>
              </a-tooltip>
            </template>
            <template #updateUserName="{ record }">
              <a-tooltip :content="`${record.updateUserName}`" position="tl">
                <div class="one-line-text">{{ record.updateUserName }}</div>
              </a-tooltip>
            </template>
            <!-- 渲染自定义字段开始TODO -->
            <template v-for="item in customFieldsColumns" :key="item.slotName" #[item.slotName]="{ record }">
              <a-tooltip
                :content="getTableFields(record.customFields, item as MsTableColumn, record.createUser)"
                position="top"
                :mouse-enter-delay="100"
                mini
              >
                <div class="one-line-text max-w-[300px]">{{
                  getTableFields(record.customFields, item as MsTableColumn, record.createUser)
                }}</div>
              </a-tooltip>
            </template>
            <!-- 渲染自定义字段结束 -->
            <template #operation="{ record }">
              <MsButton v-permission="['FUNCTIONAL_CASE:READ']" class="!mr-0" @click="handleCellClick(record)">
                {{ t('common.detail') }}
              </MsButton>
              <a-divider
                v-permission="['FUNCTIONAL_CASE:READ']"
                class="!mx-2 h-[12px]"
                direction="vertical"
                :margin="8"
              ></a-divider>
              <MsButton v-permission="['FUNCTIONAL_CASE:READ+UPDATE']" class="!mr-0" @click="operateCase(record, true)">
                {{ t('common.edit') }}
              </MsButton>
              <a-divider
                v-permission="['FUNCTIONAL_CASE:READ+UPDATE']"
                class="!mx-2 h-[12px]"
                direction="vertical"
                :margin="8"
              ></a-divider>
              <MsButton v-permission="['FUNCTIONAL_CASE:READ+ADD']" class="!mr-0" @click="operateCase(record, false)">
                {{ t('caseManagement.featureCase.copy') }}
              </MsButton>
              <a-divider
                v-permission="['FUNCTIONAL_CASE:READ+ADD']"
                class="!mx-2 h-[12px]"
                direction="vertical"
                :margin="8"
              ></a-divider>
              <span v-permission="['FUNCTIONAL_CASE:READ+DELETE']">
                <MsTableMoreAction :list="moreActions" @select="handleMoreActionSelect($event, record)" />
              </span>
            </template>

            <template v-if="(keyword || '').trim() === ''" #empty>
              <div class="flex w-full items-center justify-center p-[8px] text-[var(--color-text-4)]">
                {{ t('caseManagement.caseReview.tableNoData') }}
                <MsButton v-permission="['FUNCTIONAL_CASE:READ+ADD']" class="!mx-[8px]" @click="createCase">
                  {{ t('caseManagement.featureCase.creatingCase') }}
                </MsButton>
                <span v-permission="['FUNCTIONAL_CASE:READ+IMPORT']"> {{ t('caseManagement.featureCase.or') }} </span>
                <MsButton v-permission="['FUNCTIONAL_CASE:READ+IMPORT']" class="!mx-[8px]" @click="importCase()">
                  {{ t('common.import') }}
                </MsButton>
              </div>
            </template>
          </ms-base-table>
        </MsCacheWrapper>
        <!-- 用例表结束 -->
        <div v-else class="h-full">
          <div class="flex flex-row items-center justify-between">
            <a-popover title="" position="bottom">
              <div class="show-table-top-title">
                <div class="one-line-text max-h-[32px] max-w-[300px] text-[var(--color-text-1)]">
                  {{ moduleNamePath }}
                </div>
                <span class="text-[var(--color-text-4)]"> ({{ modulesCount[props.activeFolder] || 0 }})</span>
              </div>
              <template #content>
                <div class="max-w-[400px] text-[14px] font-medium text-[var(--color-text-1)]">
                  {{ moduleNamePath }}
                  <span class="text-[var(--color-text-4)]">({{ modulesCount[props.activeFolder] || 0 }})</span>
                </div>
              </template>
            </a-popover>
            <div class="flex items-center gap-[12px]">
              <a-radio-group
                v-model:model-value="showType"
                type="button"
                size="small"
                class="list-show-type"
                @change="handleShowTypeChange"
              >
                <a-radio value="list" class="show-type-icon !m-[2px]">
                  <MsIcon :size="14" type="icon-icon_view-list_outlined" />
                </a-radio>
                <a-radio value="minder" class="show-type-icon !m-[2px]">
                  <MsIcon :size="14" type="icon-icon_mindnote_outlined" />
                </a-radio>
              </a-radio-group>
            </div>
          </div>
          <div class="mt-[16px] h-[calc(100%-32px)] border-t border-[var(--color-text-n8)]">
            <!-- 脑图开始 -->
            <MsFeatureCaseMinder
              v-if="props.moduleCountIsInit"
              :module-id="props.activeFolder"
              :modules-count="modulesCount"
              :module-name="props.moduleName"
              @save="handleMinderSave"
            />
            <MsDrawer v-model:visible="visible" :width="480" :mask="false">
              {{ nodeData.text }}
            </MsDrawer>
            <!-- 脑图结束 -->
          </div>
        </div>
      </keep-alive>
    </div>
    <div
      v-if="showType === 'list' && caseViewTab === 'detail' && canShowCaseDetailTab && activeDetailId"
      class="h-[calc(100%-46px)]"
    >
      <CaseDetailDrawer
        ref="caseDetailDrawerRef"
        v-model:visible="showDetailDrawer"
        embed
        :detail-id="activeDetailId"
        :detail-index="activeCaseIndex"
        :table-data="propsRes.data"
        :page-change="propsEvent.pageChange"
        :pagination="propsRes.msPagination!"
        :is-edit="isEdit"
        @success="initData()"
        @nav-change="onDetailNavChange"
        @update:visible="onDetailVisibleChange"
      />
    </div>
    <a-modal
      v-model:visible="showBatchMoveDrawer"
      title-align="start"
      class="ms-modal-no-padding ms-modal-small"
      :mask-closable="false"
      :ok-text="
        t(
          isMove
            ? 'caseManagement.featureCase.batchMoveSelectedModules'
            : 'caseManagement.featureCase.batchCopySelectedModules',
          {
            number: batchParams?.currentSelectCount || batchParams?.selectedIds?.length,
          }
        )
      "
      :ok-button-props="{ disabled: selectedModuleKeys.length === 0 }"
      :cancel-button-props="{ disabled: batchMoveCaseLoading }"
      :on-before-ok="handleCaseMoveOrCopy"
      @close="handleMoveCaseModalCancel"
    >
      <template #title>
        <div class="flex w-full items-center justify-between">
          <div>
            {{
              isMove ? t('caseManagement.featureCase.batchMoveTitle') : t('caseManagement.featureCase.batchCopyTitle')
            }}
            <span class="ml-[4px] text-[var(--color-text-4)]">
              {{ t('caseManagement.featureCase.batchMove', { number: batchParams.currentSelectCount }) }}
            </span>
          </div>
          <!-- <div class="mr-2">
          <a-select class="w-[120px]" placeholder="请选择版本">
            <a-option v-for="item of versionOptions" :key="item.id" :value="item.id">{{ item.name }}</a-option>
          </a-select>
        </div> -->
        </div>
      </template>
      <FeatureCaseTree
        v-if="showBatchMoveDrawer"
        ref="caseTreeRef"
        v-model:selected-keys="selectedModuleKeys"
        v-model:group-keyword="groupKeyword"
        :active-folder="props.activeFolder"
        :is-expand-all="true"
        :is-modal="true"
        @case-node-select="caseNodeSelect"
      ></FeatureCaseTree>
    </a-modal>
    <MsExportDrawer
      v-model:visible="showExportVisible"
      :export-loading="exportLoading"
      :all-data="
        exportType === 'exportExcel'
          ? exportOptionData
          : { systemColumns: exportOptionData.systemColumns, customColumns: exportOptionData.customColumns }
      "
      :disabled-cancel-keys="['name']"
      :drawer-title-props="{
        title:
          exportType === 'exportExcel'
            ? t('caseManagement.featureCase.exportExcel')
            : t('caseManagement.featureCase.exportXMindNoUnit'),
        count: batchParams.currentSelectCount,
      }"
      @confirm="exportConfirm"
    >
      <template v-if="exportType === 'exportExcel'" #footerLeft>
        <div class="flex items-center gap-[8px]">
          <div>{{ t('caseManagement.featureCase.exportExcel.exportFormat') }}</div>
          <a-radio-group v-model:model-value="isMerge">
            <a-radio :value="false">
              {{ t('common.default') }}
              <a-tooltip :content="t('caseManagement.featureCase.exportExcel.defaultTip')">
                <MsIcon
                  class="ml-[4px] text-[var(--color-text-brand)] hover:text-[rgb(var(--primary-4))]"
                  type="icon-icon-maybe_outlined"
                />
              </a-tooltip>
            </a-radio>
            <a-radio :value="true">
              {{ t('caseManagement.featureCase.exportExcel.cellSplitting') }}
              <a-tooltip :content="t('caseManagement.featureCase.exportExcel.cellSplittingTip')">
                <MsIcon
                  class="ml-[4px] text-[var(--color-text-brand)] hover:text-[rgb(var(--primary-4))]"
                  type="icon-icon-maybe_outlined"
                />
              </a-tooltip>
            </a-radio>
          </a-radio-group>
        </div>
      </template>
    </MsExportDrawer>
    <BatchEditModal
      v-model:visible="showEditModel"
      :batch-params="batchParams"
      :active-folder="props.activeFolder"
      :offspring-ids="props.offspringIds"
      :condition="conditionParams"
      @success="successHandler"
    />
    <BatchExecResultModal
      v-model:visible="showBatchExecResultModal"
      :batch-params="batchParams"
      :active-folder="props.activeFolder"
      :offspring-ids="props.offspringIds"
      :condition="conditionParams"
      @success="successHandler"
    />
    <BatchUpdateExecutorModal
      v-model:visible="showBatchExecutorModal"
      :count="batchParams?.currentSelectCount || batchParams?.selectedIds?.length || 0"
      :params="(batchExecutorParams as any)"
      :batch-update-executor="batchUpdateExecutor"
      :show-title-count="true"
      @load-list="successHandler"
    />
    <AddDemandModal
      ref="demandRef"
      v-model:visible="showDemandModel"
      :loading="confirmLoading"
      :case-id="caseId"
      :form="modelForm"
      @save="actionDemand"
    />
    <ThirdDemandDrawer
      v-model:visible="showThirdDrawer"
      :case-id="caseId"
      :drawer-loading="drawerLoading"
      :platform-info="platformInfo"
      @save="saveThirdDemand"
    />
    <!-- AI 生成 -->
    <MsAIDrawer
      v-if="isInitAiDrawer"
      v-model:visible="aiDrawerVisible"
      type="case"
      :module-id="props.activeFolder"
      :template-id="templateId"
      @sync-feature-case="handleSyncFeatureCase"
      @sync-success="initData()"
    />
  </div>
</template>

<script setup lang="ts">
  import { computed, nextTick, reactive, ref } from 'vue';
  import { useRoute, useRouter } from 'vue-router';
  import { Message, TableChangeExtra, TableData } from '@arco-design/web-vue';
  import { cloneDeep } from 'lodash-es';
  import dayjs from 'dayjs';

  import { getFilterCustomFields, MsAdvanceFilter } from '@/components/pure/ms-advance-filter';
  import { FilterFormItem, FilterResult } from '@/components/pure/ms-advance-filter/type';
  import MsAiButton from '@/components/pure/ms-ai-button/index.vue';
  import MsAiTag from '@/components/pure/ms-ai-tag/index.vue';
  import MsButton from '@/components/pure/ms-button/index.vue';
  import MsCacheWrapper from '@/components/pure/ms-cache-wrapper/index.vue';
  import MsDrawer from '@/components/pure/ms-drawer/index.vue';
  import { MsExportDrawerMap, MsExportDrawerOption } from '@/components/pure/ms-export-drawer/types';
  import MsIcon from '@/components/pure/ms-icon-font/index.vue';
  import MsBaseTable from '@/components/pure/ms-table/base-table.vue';
  import type {
    BatchActionConfig,
    BatchActionParams,
    BatchActionQueryParams,
    MsTableColumn,
  } from '@/components/pure/ms-table/type';
  import { MsTableProps } from '@/components/pure/ms-table/type';
  import useTable from '@/components/pure/ms-table/useTable';
  import MsTableMoreAction from '@/components/pure/ms-table-more-action/index.vue';
  import { ActionsItem } from '@/components/pure/ms-table-more-action/types';
  import caseLevel from '@/components/business/ms-case-associate/caseLevel.vue';
  import ExecuteStatusTag from '@/components/business/ms-case-associate/executeResult.vue';
  import MsFeatureCaseMinder from '@/components/business/ms-minders/featureCaseMinder/index.vue';
  import BatchEditModal from './batchEditModal.vue';
  import BatchExecResultModal from './batchExecResultModal.vue';
  import CaseDetailDrawer from './caseDetailDrawer.vue';
  import FeatureCaseTree from './caseTree.vue';
  import ExportHistoryDrawer from './ExportHistoryDrawer.vue';
  import ImportCase from './import/index.vue';
  import AddDemandModal from './tabContent/tabDemand/addDemandModal.vue';
  import ThirdDemandDrawer from './tabContent/tabDemand/thirdDemandDrawer.vue';
  import BatchUpdateExecutorModal from '@/views/test-plan/testPlan/components/batchUpdateExecutorModal.vue';

  import MSR from '@/api/http';
  import {
    batchAssociationDemand,
    batchCopyToModules,
    batchMoveToModules,
    batchUpdateExecutor,
    dragSort,
    exportExcelCase,
    exportXMindCase,
    getCaseDefaultFields,
    getCaseDetail,
    getCaseDownloadFile,
    getCaseExportConfig,
    getCaseExportTask,
    getCaseList,
    getCustomFieldsTable,
    getPersonalProgress,
    getRecentCaseExports,
    stopCaseExport,
    updateCaseRequest,
  } from '@/api/modules/case-management/featureCase';
  import { getCaseRelatedInfo } from '@/api/modules/project-management/menuManagement';
  import type { PlanCaseSyncJob } from '@/api/modules/test-plan/testPlan';
  import {
    cancelPlanCaseSyncJob,
    createPlanCaseSyncJob,
    getPlanCaseSyncJob,
    GetTestPlanUsers,
    retryPlanCaseSyncJob,
  } from '@/api/modules/test-plan/testPlan';
  import { NAV_NAVIGATION } from '@/config/workbench';
  import { useI18n } from '@/hooks/useI18n';
  import useModal from '@/hooks/useModal';
  import useSinglePlanOverview from '@/hooks/useSinglePlanOverview';
  import { useAppStore, useTableStore, useUserStore } from '@/store';
  import useCacheStore from '@/store/modules/cache/cache';
  import useFeatureCaseStore from '@/store/modules/case/featureCase';
  import useMinderStore from '@/store/modules/components/minder-editor';
  import { ShowType } from '@/store/modules/components/minder-editor/types';
  import useAIStore from '@/store/modules/setting/ai';
  import { downloadByteFile, filterTreeNode, findNodeByKey, findNodePathByKey, getGenerateId, mapTree } from '@/utils';
  import watchCaseExportNotifications from '@/utils/caseExportNotifications';
  import { hasAllPermission, hasAnyPermission, hasTabVisible } from '@/utils/permission';

  import { AiCaseTransformResult } from '@/models/ai';
  import type { ReviewUserItem } from '@/models/caseManagement/caseReview';
  import type {
    CaseManagementTable,
    CaseModuleQueryParams,
    CreateOrUpdateDemand,
    CustomAttributes,
    DemandItem,
    DragCase,
    FunctionalCasePersonalProgress,
    FunctionalCaseTestPlanOverview,
  } from '@/models/caseManagement/featureCase';
  import { ModuleTreeNode } from '@/models/common';
  import { FilterType, ViewTypeEnum } from '@/enums/advancedFilterEnum';
  import { CacheTabTypeEnum } from '@/enums/cacheTabEnum';
  import { LastExecuteResults } from '@/enums/caseEnum';
  import { MinderKeyEnum } from '@/enums/minderEnum';
  import { CaseManagementRouteEnum, RouteEnum } from '@/enums/routeEnum';
  import { ColumnEditTypeEnum, SelectAllEnum, TableKeyEnum } from '@/enums/tableEnum';
  import { FilterRemoteMethodsEnum, FilterSlotNameEnum } from '@/enums/tableFilterEnum';
  import { WorkNavValueEnum } from '@/enums/workbenchEnum';

  import { executionResultMap, getCaseLevels, getTableFields, statusIconMap } from './utils';
  import type { LabelValue } from '@arco-design/web-vue/es/tree-select/interface';

  const MsAIDrawer = defineAsyncComponent(() => import('@/components/business/ms-ai-drawer/index.vue'));

  const cacheStore = useCacheStore();

  const MsExportDrawer = defineAsyncComponent(() => import('@/components/pure/ms-export-drawer/index.vue'));

  const { openModal } = useModal();
  const { t } = useI18n();
  const router = useRouter();
  const route = useRoute();
  const appStore = useAppStore();
  const featureCaseStore = useFeatureCaseStore();
  const tableStore = useTableStore();

  const props = defineProps<{
    activeFolder: string;
    moduleName: string;
    offspringIds: string[]; // 当前选中文件夹的所有子孙节点id
    moduleCountIsInit: boolean;
    dimension?: 'project' | 'system';
  }>();

  const emit = defineEmits<{
    (e: 'init', params: CaseModuleQueryParams, refreshModule?: boolean): void;
    (e: 'initModules'): void;
    (e: 'setActiveFolder', options?: { preserveAdvancedFilter?: boolean }): void;
  }>();

  const minderStore = useMinderStore();
  const aiStore = useAIStore();

  const keyword = ref<string>('');
  const groupKeyword = ref<string>('');

  const showType = ref<ShowType>('list');

  const modulesCount = computed(() => {
    return featureCaseStore.modulesCount;
  });

  const isInitAiDrawer = ref<boolean>(false);
  const aiDrawerVisible = ref<boolean>(false);
  function openAI() {
    isInitAiDrawer.value = true;
    aiDrawerVisible.value = true;
  }

  function handleSyncFeatureCase(detail: AiCaseTransformResult) {
    aiDrawerVisible.value = false;
    router.push({
      name: CaseManagementRouteEnum.CASE_MANAGEMENT_CASE_DETAIL,
      query: {
        aiCreate: 'Y',
      },
      state: {
        detail: JSON.stringify(detail),
      },
    });
  }

  function handleShowTypeChange(val: string | number | boolean) {
    minderStore.setShowType(MinderKeyEnum.FEATURE_CASE_MINDER, val as ShowType);
    if (minderStore.minderUnsaved && val === 'list') {
      showType.value = 'minder';
      openModal({
        type: 'warning',
        title: t('common.tip'),
        content: t('ms.minders.leaveUnsavedTip'),
        okText: t('common.confirm'),
        cancelText: t('common.cancel'),
        okButtonProps: {
          status: 'normal',
        },
        onBeforeOk: async () => {
          showType.value = 'list';
        },
        hideCancel: false,
      });
    } else if (val === 'minder') {
      // 切换到脑图刷新模块统计
      emit('init', { moduleIds: [props.activeFolder], projectId: appStore.currentProjectId, pageSize: 10, current: 1 });
    }
  }

  const caseTreeData = computed(() => {
    return mapTree<ModuleTreeNode>(featureCaseStore.caseTree, (e) => {
      return {
        ...e,
        draggable: false,
      };
    });
  });
  const currentProjectId = computed(() => appStore.currentProjectId);

  const visible = ref<boolean>(false);
  const nodeData = ref<any>({});

  const hasOperationPermission = computed(() =>
    hasAnyPermission(['FUNCTIONAL_CASE:READ', 'FUNCTIONAL_CASE:READ+UPDATE', 'FUNCTIONAL_CASE:READ+DELETE'])
  );
  const hasCaseUpdatePermission = computed(() => hasAnyPermission(['FUNCTIONAL_CASE:READ+UPDATE']));
  const inlineSaving = reactive<Record<string, boolean>>({});
  const inlineOriginalValues = new Map<string, unknown>();
  const executorOptions = ref<Array<{ label: string; value: string }>>([]);
  const executorOptionsLoading = ref(false);

  function rememberInlineValue(record: CaseManagementTable, field: 'lastExecuteResult' | 'executeUser') {
    inlineOriginalValues.set(`${record.id}:${field}`, record[field]);
  }

  async function loadExecutorOptions() {
    try {
      executorOptionsLoading.value = true;
      const users = await GetTestPlanUsers(currentProjectId.value, '');
      executorOptions.value = users.map((user: ReviewUserItem) => ({ label: user.name, value: user.id }));
    } finally {
      executorOptionsLoading.value = false;
    }
  }

  async function updateExecuteResult(record: CaseManagementTable, value?: string) {
    const key = `${record.id}:lastExecuteResult`;
    const savingKey = `${record.id}:result`;
    const original = inlineOriginalValues.get(key) as string | undefined;
    if (original === value || inlineSaving[savingKey]) return;
    try {
      inlineSaving[savingKey] = true;
      const detailResult = await getCaseDetail(record.id);
      await updateCaseRequest({
        request: {
          ...detailResult,
          lastExecuteResult: value || '',
          // eslint-disable-next-line no-use-before-define
          customFields: getCustomMaps(detailResult),
        },
        fileList: [],
      });
      Message.success(t('common.updateSuccess'));
      // eslint-disable-next-line no-use-before-define
      await initData();
    } catch (error) {
      record.lastExecuteResult = original || '';
    } finally {
      inlineSaving[savingKey] = false;
      inlineOriginalValues.delete(key);
    }
  }

  async function updateExecutor(record: CaseManagementTable, value?: string) {
    const key = `${record.id}:executeUser`;
    const savingKey = `${record.id}:executor`;
    const original = inlineOriginalValues.get(key) as string | undefined;
    if (original === value || inlineSaving[savingKey]) return;
    try {
      inlineSaving[savingKey] = true;
      await batchUpdateExecutor({
        selectIds: [record.id],
        projectId: currentProjectId.value,
        moduleIds: [],
        selectAll: false,
        excludeIds: [],
        condition: {},
        userId: value || '',
      });
      Message.success(t('common.updateSuccess'));
      // eslint-disable-next-line no-use-before-define
      await initData();
    } catch (error) {
      record.executeUser = original;
    } finally {
      inlineSaving[savingKey] = false;
      inlineOriginalValues.delete(key);
    }
  }

  const executeResultOptions = computed(() => {
    return Object.keys(executionResultMap).map((key) => {
      return {
        value: key,
        label: executionResultMap[key].statusText,
      };
    });
  });
  const reviewResultOptions = computed(() => {
    return Object.keys(statusIconMap).map((key) => {
      return {
        value: key,
        label: statusIconMap[key].statusText,
      };
    });
  });

  const firstStaticColumn: MsTableColumn = [
    {
      'title': 'ID',
      'dataIndex': 'num',
      'slotName': 'num',
      'sortIndex': 1,
      'sortable': {
        sortDirections: ['ascend', 'descend'],
        sorter: true,
      },
      'width': 150,
      'showTooltip': true,
      'columnSelectorDisabled': true,
      'filter-icon-align-left': true,
    },
    {
      title: 'caseManagement.featureCase.tableColumnName',
      slotName: 'name',
      dataIndex: 'name',
      showInTable: true,
      showTooltip: true,
      width: 180,
      editType: hasAnyPermission(['FUNCTIONAL_CASE:READ+UPDATE']) ? ColumnEditTypeEnum.INPUT : undefined,
      sortable: {
        sortDirections: ['ascend', 'descend'],
        sorter: true,
      },
      showDrag: false,
      columnSelectorDisabled: true,
    },
  ];

  const caseLevelColumn: MsTableColumn = [
    {
      title: 'caseManagement.featureCase.tableColumnLevel',
      slotName: 'caseLevel',
      dataIndex: 'caseLevel',
      filterConfig: {
        options: [],
        filterSlotName: FilterSlotNameEnum.CASE_MANAGEMENT_CASE_LEVEL,
      },
      showInTable: true,
      width: 150,
      showDrag: true,
    },
  ];
  const operationColumn: MsTableColumn = [
    {
      title: hasOperationPermission.value ? 'caseManagement.featureCase.tableColumnActions' : '',
      slotName: 'operation',
      dataIndex: 'operation',
      fixed: 'right',
      showInTable: true,
      showDrag: false,
      width: hasOperationPermission.value ? 190 : 50,
    },
  ];

  const lastStaticColumn: MsTableColumn = [
    {
      title: 'caseManagement.featureCase.tableColumnReviewResult',
      dataIndex: 'reviewStatus',
      slotName: 'reviewStatus',
      filterConfig: {
        options: reviewResultOptions.value,
        filterSlotName: FilterSlotNameEnum.CASE_MANAGEMENT_REVIEW_RESULT,
      },
      showInTable: true,
      width: 150,
      showDrag: true,
    },
    {
      title: 'caseManagement.featureCase.tableColumnExecutionResult',
      dataIndex: 'lastExecuteResult',
      slotName: 'lastExecuteResult',
      filterConfig: {
        options: executeResultOptions.value,
        filterSlotName: FilterSlotNameEnum.CASE_MANAGEMENT_EXECUTE_RESULT,
      },
      showInTable: true,
      width: 150,
      showDrag: true,
    },
    {
      title: 'caseManagement.featureCase.tableColumnLastExecuteTime',
      dataIndex: 'lastExecuteTime',
      slotName: 'lastExecuteTime',
      sortable: {
        sortDirections: ['ascend', 'descend'],
        sorter: true,
      },
      showInTable: true,
      width: 200,
      showDrag: true,
    },
    {
      title: 'caseManagement.featureCase.tableColumnExecutor',
      dataIndex: 'executeUser',
      slotName: 'executeUserName',
      showInTable: true,
      width: 120,
      showDrag: true,
      showTooltip: true,
      filterConfig: {
        mode: 'remote',
        loadOptionParams: {
          projectId: appStore.currentProjectId,
        },
        remoteMethod: FilterRemoteMethodsEnum.PROJECT_PERMISSION_MEMBER,
      },
    },
    {
      title: 'caseManagement.featureCase.tableColumnLastExecutor',
      dataIndex: 'lastExecuteUser',
      slotName: 'lastExecuteUserName',
      showInTable: true,
      width: 120,
      showDrag: true,
      showTooltip: true,
      filterConfig: {
        mode: 'remote',
        loadOptionParams: {
          projectId: appStore.currentProjectId,
        },
        remoteMethod: FilterRemoteMethodsEnum.PROJECT_PERMISSION_MEMBER,
      },
    },
    // {
    //   title: 'caseManagement.featureCase.tableColumnVersion',
    //   slotName: 'versionName',
    //   dataIndex: 'versionName',
    //   width: 300,
    //   showTooltip: true,
    //   showInTable: true,
    //   showDrag: true,
    // },
    {
      title: 'caseManagement.featureCase.tableColumnModule',
      slotName: 'moduleId',
      dataIndex: 'moduleId',
      showInTable: true,
      width: 200,
      showDrag: true,
    },
    {
      title: 'caseManagement.featureCase.tableColumnTag',
      slotName: 'tags',
      dataIndex: 'tags',
      showInTable: true,
      isTag: true,
      width: 300,
      showDrag: true,
    },
    {
      title: 'caseManagement.featureCase.tableColumnUpdateUser',
      slotName: 'updateUserName',
      dataIndex: 'updateUser',
      filterConfig: {
        mode: 'remote',
        loadOptionParams: {
          projectId: appStore.currentProjectId,
        },
        remoteMethod: FilterRemoteMethodsEnum.PROJECT_PERMISSION_MEMBER,
      },
      showInTable: true,
      width: 200,
      showDrag: true,
    },
    {
      title: 'caseManagement.featureCase.tableColumnUpdateTime',
      slotName: 'updateTime',
      dataIndex: 'updateTime',
      sortable: {
        sortDirections: ['ascend', 'descend'],
        sorter: true,
      },
      showInTable: true,
      width: 200,
      showDrag: true,
    },
    {
      title: 'caseManagement.featureCase.tableColumnCreateUser',
      slotName: 'createUserName',
      dataIndex: 'createUser',
      filterConfig: {
        mode: 'remote',
        loadOptionParams: {
          projectId: appStore.currentProjectId,
        },
        remoteMethod: FilterRemoteMethodsEnum.PROJECT_PERMISSION_MEMBER,
      },
      showInTable: true,
      width: 200,
      showDrag: true,
    },
    {
      title: 'caseManagement.featureCase.tableColumnCreateTime',
      slotName: 'createTime',
      dataIndex: 'createTime',
      showInTable: true,
      sortable: {
        sortDirections: ['ascend', 'descend'],
        sorter: true,
      },
      width: 200,
      showDrag: true,
    },
  ];

  const platformInfo = ref<Record<string, any>>({});

  const batchMoreActions = computed<BatchActionParams[]>(() => {
    const addDemandAction = [
      {
        label: 'caseManagement.featureCase.addDemand',
        eventTag: 'addDemand',
        permission: ['FUNCTIONAL_CASE:READ+UPDATE'],
      },
    ];
    const linkDemandAction = [
      {
        label: 'caseManagement.featureCase.associatedDemand',
        eventTag: 'associatedDemand',
        permission: ['FUNCTIONAL_CASE:READ+UPDATE'],
      },
    ];
    const deleteMoreAction = [
      {
        isDivider: true,
      },
      {
        label: 'common.delete',
        eventTag: 'delete',
        permission: ['FUNCTIONAL_CASE:READ+DELETE'],
        danger: true,
      },
    ];
    if (!Object.keys(platformInfo.value).length) {
      return [...addDemandAction, ...deleteMoreAction];
    }
    return [...addDemandAction, ...linkDemandAction, ...deleteMoreAction];
  });

  const tableBatchActions: BatchActionConfig = {
    baseAction: [
      {
        label: 'caseManagement.featureCase.export',
        eventTag: 'export',
        permission: ['FUNCTIONAL_CASE:READ+EXPORT'],
        children: [
          {
            label: 'caseManagement.featureCase.exportExcelXlsx',
            eventTag: 'exportExcel',
          },
          {
            label: 'caseManagement.featureCase.exportXMind',
            eventTag: 'exportXMind',
          },
        ],
      },
      {
        label: 'common.edit',
        eventTag: 'batchEdit',
        permission: ['FUNCTIONAL_CASE:READ+UPDATE'],
      },
      {
        label: 'caseManagement.featureCase.moveTo',
        eventTag: 'batchMoveTo',
        permission: ['FUNCTIONAL_CASE:READ+UPDATE'],
      },
      {
        label: 'caseManagement.featureCase.copyTo',
        eventTag: 'batchCopyTo',
        permission: ['FUNCTIONAL_CASE:READ+ADD'],
      },
    ],
    moreAction: [],
  };

  const caseLevelFields = ref<Record<string, any>>({});

  const caseLevelList = computed(() => {
    return caseLevelFields.value?.options || [];
  });

  const filterConfigList = computed<FilterFormItem[]>(() => [
    {
      title: 'caseManagement.featureCase.tableColumnID',
      dataIndex: 'num',
      type: FilterType.INPUT,
    },
    {
      title: 'caseManagement.featureCase.tableColumnName',
      dataIndex: 'name',
      type: FilterType.INPUT,
    },
    {
      title: 'caseManagement.featureCase.tableColumnLevel',
      dataIndex: 'caseLevel',
      type: FilterType.SELECT,
      selectProps: {
        multiple: true,
        valueKey: 'value',
        labelKey: 'text',
        options: caseLevelList.value,
      },
    },
    {
      title: 'common.belongModule',
      dataIndex: 'moduleId',
      type: FilterType.TREE_SELECT,
      treeSelectData: caseTreeData.value,
      treeSelectProps: {
        fieldNames: {
          title: 'name',
          key: 'id',
          children: 'children',
        },
        multiple: true,
        treeCheckable: true,
        treeCheckStrictly: true,
      },
    },
    {
      title: 'caseManagement.featureCase.tableColumnReviewResult',
      dataIndex: 'reviewStatus',
      type: FilterType.SELECT,
      selectProps: {
        multiple: true,
        options: reviewResultOptions.value,
      },
    },
    {
      title: 'caseManagement.featureCase.tableColumnExecutionResult',
      dataIndex: 'lastExecuteResult',
      type: FilterType.SELECT,
      selectProps: {
        multiple: true,
        options: executeResultOptions.value,
      },
    },
    {
      title: 'caseManagement.featureCase.associatedDemand',
      dataIndex: 'demand',
      type: FilterType.INPUT,
    },
    {
      title: 'caseManagement.featureCase.relatedAttachments',
      dataIndex: 'attachment',
      type: FilterType.INPUT,
    },
    {
      title: 'common.creator',
      dataIndex: 'createUser',
      type: FilterType.MEMBER,
    },
    {
      title: 'caseManagement.featureCase.tableColumnExecutor',
      dataIndex: 'executeUser',
      type: FilterType.MEMBER,
    },
    {
      title: 'caseManagement.featureCase.tableColumnLastExecutor',
      dataIndex: 'lastExecuteUser',
      type: FilterType.MEMBER,
    },
    {
      title: 'common.createTime',
      dataIndex: 'createTime',
      type: FilterType.DATE_PICKER,
    },
    {
      title: 'common.updateUserName',
      dataIndex: 'updateUser',
      type: FilterType.MEMBER,
    },
    {
      title: 'common.updateTime',
      dataIndex: 'updateTime',
      type: FilterType.DATE_PICKER,
    },
    {
      title: 'common.tag',
      dataIndex: 'tags',
      type: FilterType.TAGS_INPUT,
      numberProps: {
        min: 0,
        precision: 0,
      },
    },
  ]);
  const searchCustomFields = ref<FilterFormItem[]>([]);

  async function initFilter() {
    try {
      const result = await getCustomFieldsTable(currentProjectId.value);
      searchCustomFields.value = getFilterCustomFields(result); // 处理自定义字段
    } catch (error) {
      // eslint-disable-next-line no-console
      console.log(error);
    }
  }

  function getCustomMaps(detailResult: CaseManagementTable) {
    const { customFields } = detailResult;
    return customFields.map((item: any) => {
      return {
        fieldId: item.fieldId,
        value: Array.isArray(item.defaultValue) ? JSON.stringify(item.defaultValue) : item.defaultValue,
      };
    });
  }
  /**
   * 处理更新用例参数
   * @param detailResult 详情字段
   */
  function getUpdateParams(detailResult: CaseManagementTable, name: string) {
    return {
      request: {
        ...detailResult,
        name,
        customFields: getCustomMaps(detailResult),
      },
      fileList: [],
    };
  }

  /**
   * 更新用例名称
   */
  async function updateCaseName(record: CaseManagementTable) {
    try {
      const detailResult = await getCaseDetail(record.id);
      const params = await getUpdateParams(detailResult, record.name);
      await updateCaseRequest(params);
      Message.success(t('common.updateSuccess'));
      return Promise.resolve(true);
    } catch (error) {
      console.log(error);
      return Promise.resolve(false);
    }
  }

  function formatTime(time?: number | string) {
    return time ? dayjs(time).format('YYYY-MM-DD HH:mm:ss') : '-';
  }

  function formatOverviewId(num: number | undefined, id?: string) {
    return num ? `${num}` : id || '-';
  }

  function formatOverviewTitle(name: string | undefined, num: number | undefined, id?: string) {
    return `${name || '-'}（${formatOverviewId(num, id)}）`;
  }

  function normalizeRate(rate?: number) {
    const value = Number(rate || 0);
    if (Number.isNaN(value)) return 0;
    return Math.min(Math.max(value, 0), 100);
  }

  function formatPlanProgressTooltip(plan: FunctionalCaseTestPlanOverview) {
    return `${t('caseManagement.featureCase.testPlanSummary')}: ${formatOverviewTitle(
      plan.name,
      plan.num,
      plan.id
    )}, ${t('caseManagement.caseReview.passRate')}: ${plan.passed || 0}/${plan.total || 0}, ${normalizeRate(
      plan.rate
    )}%`;
  }

  function buildPersonalProgressSegments(progress?: FunctionalCasePersonalProgress) {
    const total = Number(progress?.total || 0);
    const segments = [
      {
        key: 'passed',
        count: Number(progress?.passed || 0),
        label: t('caseManagement.featureCase.progressPassed'),
        className: 'is-passed',
      },
      {
        key: 'failed',
        count: Number(progress?.failed || 0),
        label: t('caseManagement.featureCase.progressFailed'),
        className: 'is-failed',
      },
      {
        key: 'blocked',
        count: Number(progress?.blocked || 0),
        label: t('caseManagement.featureCase.progressBlocked'),
        className: 'is-blocked',
      },
      {
        key: 'skipped',
        count: Number(progress?.skipped || 0),
        label: t('caseManagement.featureCase.progressSkipped'),
        className: 'is-skipped',
      },
      {
        key: 'unexecuted',
        count: Number(progress?.unexecuted || 0),
        label: t('caseManagement.featureCase.progressUnexecuted'),
        className: 'is-unexecuted',
      },
    ];
    return segments.map((segment) => {
      const rate = total ? Math.round((segment.count / total) * 10000) / 100 : 0;
      return {
        ...segment,
        rate,
        tooltip: `${segment.label}：${segment.count}，${rate}%`,
      };
    });
  }

  const initDefaultFields = ref<CustomAttributes[]>([]);

  const tableProps = ref<Partial<MsTableProps<CaseManagementTable>>>({
    tableKey: TableKeyEnum.CASE_MANAGEMENT_TABLE,
    msPagination: {
      current: 1,
      pageSize: 10,
      total: 0,
      showPageSize: true,
      pageSizeOptions: [10, 20, 50, 100],
      hideOnSinglePage: false,
      autoAdjust: false,
    },
    selectable: true,
    showSetting: true,
    // Let the page scroll on small screens instead of shrinking the body to a few rows.
    heightUsed: 0,
    scroll: { x: 1400 },
    draggable: { type: 'handle' },
    paginationSize: 'mini',
    draggableCondition: true,
  });

  const {
    propsRes,
    propsEvent,
    viewId,
    advanceFilter,
    loadList,
    setLoadListParams,
    resetSelector,
    setKeyword,
    setAdvanceFilter,
  } = useTable(
    getCaseList,
    tableProps.value,
    (record) => {
      return {
        ...record,
        tags: (record.tags || []).map((item: string, i: number) => {
          return {
            id: `${record.id}-${i}`,
            name: item,
          };
        }),
        visible: false,
        showModuleTree: false,
        caseLevel: getCaseLevels(record.customFields),
      };
    },
    updateCaseName
  );

  const tableEventHandlers = computed(() => {
    const events: Record<string, any> = { ...propsEvent.value };
    delete events.filterChange;
    return events;
  });

  const pageCaseRows = computed(() => (propsRes.value.data || []) as CaseManagementTable[]);

  const pageCaseTestPlans = computed(() => {
    const planMap = new Map<string, FunctionalCaseTestPlanOverview>();
    pageCaseRows.value.forEach((record) => {
      (record.testPlans || []).forEach((plan) => {
        const key = plan.id || `${plan.num || ''}-${plan.name || ''}`;
        if (!planMap.has(key)) {
          planMap.set(key, plan);
        }
      });
    });
    return Array.from(planMap.values());
  });

  const { selectedPlanId: selectedOverviewPlanId, selectedPlan: selectedOverviewPlan } = useSinglePlanOverview(
    () => pageCaseTestPlans.value,
    () => currentProjectId.value
  );

  const emptyPersonalProgress = (): FunctionalCasePersonalProgress => ({
    total: 0,
    executed: 0,
    passed: 0,
    failed: 0,
    blocked: 0,
    skipped: 0,
    unexecuted: 0,
  });

  const pageCasePersonalProgress = ref<FunctionalCasePersonalProgress>(emptyPersonalProgress());

  async function loadPageCasePersonalProgress() {
    if (!appStore.currentProjectId) {
      pageCasePersonalProgress.value = emptyPersonalProgress();
      return;
    }
    try {
      pageCasePersonalProgress.value =
        (await getPersonalProgress(appStore.currentProjectId)) || emptyPersonalProgress();
    } catch (error) {
      pageCasePersonalProgress.value = emptyPersonalProgress();
    }
  }

  const hasUpdatePermission = computed(() => hasAnyPermission(['FUNCTIONAL_CASE:READ+UPDATE']));

  watch(
    () => hasUpdatePermission.value,
    (val) => {
      tableProps.value.draggableCondition = val;
    },
    {
      immediate: true,
    }
  );

  const initBatchParams: BatchActionQueryParams = {
    selectedIds: [],
    selectAll: false,
    excludeIds: [],
    currentSelectCount: 0,
  };
  const batchParams = ref<BatchActionQueryParams>(cloneDeep(initBatchParams));

  const msAdvanceFilterRef = ref<InstanceType<typeof MsAdvanceFilter>>();
  const restoredAdvancedSearchActive = ref(false);
  const CASE_TABLE_FILTER_CACHE_PREFIX = 'MS_CASE_MANAGEMENT_TABLE_FILTER_STATE:';

  type CaseTableFilterCache = {
    keyword?: string;
    tableFilter?: Record<string, any>;
    advanceFilter?: FilterResult;
    viewId?: string;
    isAdvanced?: boolean;
  };

  const restoredFilterForDrawer = ref<CaseTableFilterCache | undefined>();

  function getCaseTableFilterCacheKey() {
    return `${CASE_TABLE_FILTER_CACHE_PREFIX}${currentProjectId.value || 'unknown'}`;
  }

  function normalizeAdvanceFilter(filter: FilterResult = advanceFilter): FilterResult {
    return {
      searchMode: filter?.searchMode || 'AND',
      conditions: (filter?.conditions || []).filter((item) => {
        if (!item.name || !item.operator) {
          return false;
        }
        if (['EMPTY', 'NOT_EMPTY'].includes(item.operator as string)) {
          return true;
        }
        const { value } = item;
        if (Array.isArray(value)) {
          return value.length > 0;
        }
        return value !== undefined && value !== null && value !== '';
      }),
    };
  }

  function hasValidAdvanceFilter(filter: FilterResult = advanceFilter) {
    return (normalizeAdvanceFilter(filter).conditions?.length || 0) > 0;
  }

  const conditionParams = computed(() => {
    return {
      keyword: keyword.value,
      filter: propsRes.value.filter,
      viewId: viewId.value,
      combineSearch: normalizeAdvanceFilter(advanceFilter),
    };
  });

  function hasTableFilter(filter: Record<string, any> = {}) {
    return Object.values(filter).some((value) => {
      if (Array.isArray(value)) {
        return value.length > 0;
      }
      return value !== undefined && value !== null && value !== '';
    });
  }

  function clearCaseTableFilterCache() {
    if (!currentProjectId.value) return;
    sessionStorage.removeItem(getCaseTableFilterCacheKey());
    localStorage.removeItem(getCaseTableFilterCacheKey());
  }

  function persistCaseTableFilterState() {
    if (!currentProjectId.value) return;
    const tableFilter = cloneDeep(propsRes.value.filter || {});
    const currentAdvanceFilter = normalizeAdvanceFilter(cloneDeep(advanceFilter));
    const isAdvanced =
      !!msAdvanceFilterRef.value?.isAdvancedSearchMode ||
      restoredAdvancedSearchActive.value ||
      hasValidAdvanceFilter(currentAdvanceFilter);
    const cache: CaseTableFilterCache = {
      keyword: keyword.value,
      tableFilter,
      advanceFilter: currentAdvanceFilter,
      viewId: isAdvanced ? viewId.value : '',
      isAdvanced,
    };
    if (!keyword.value && !hasTableFilter(tableFilter) && !isAdvanced) {
      clearCaseTableFilterCache();
      return;
    }
    localStorage.setItem(getCaseTableFilterCacheKey(), JSON.stringify(cache));
    sessionStorage.removeItem(getCaseTableFilterCacheKey());
  }

  function restoreCaseTableFilterState() {
    if (!currentProjectId.value || route.query.home || route.query.view) return;
    const raw =
      localStorage.getItem(getCaseTableFilterCacheKey()) || sessionStorage.getItem(getCaseTableFilterCacheKey());
    if (!raw) return;
    try {
      const cache = JSON.parse(raw) as CaseTableFilterCache;
      keyword.value = cache.keyword || '';
      setKeyword(keyword.value);
      const cachedAdvanceFilter = normalizeAdvanceFilter(cache.advanceFilter);
      if (cache.advanceFilter && (cache.isAdvanced || hasValidAdvanceFilter(cachedAdvanceFilter))) {
        setAdvanceFilter(cachedAdvanceFilter, cache.viewId || '');
        restoredAdvancedSearchActive.value = true;
        restoredFilterForDrawer.value = { ...cache, advanceFilter: cachedAdvanceFilter };
      } else if (cache.tableFilter) {
        restoredAdvancedSearchActive.value = false;
        propsRes.value.filter = cloneDeep(cache.tableFilter);
      }
    } catch {
      clearCaseTableFilterCache();
    }
  }

  async function restoreAdvancedFilterDrawerState() {
    await nextTick();
    const cache = restoredFilterForDrawer.value;
    if (cache?.advanceFilter) {
      msAdvanceFilterRef.value?.restoreFilterState(cache.advanceFilter, cache.viewId, true);
    }
  }

  const isAdvancedSearchMode = computed(
    () =>
      msAdvanceFilterRef.value?.isAdvancedSearchMode ||
      restoredAdvancedSearchActive.value ||
      hasValidAdvanceFilter(advanceFilter)
  );
  async function initTableParams() {
    let moduleIds: string[] = [];
    if (props.activeFolder !== 'all' && props.activeFolder !== 'unclassified-system' && !isAdvancedSearchMode.value) {
      moduleIds = [props.activeFolder];
      const getAllChildren = await tableStore.getSubShow(TableKeyEnum.CASE_MANAGEMENT_TABLE);
      if (getAllChildren) {
        moduleIds = [props.activeFolder, ...props.offspringIds];
      }
    }

    const isSystemDimension = props.dimension === 'system';
    const dimension = (isSystemDimension ? 'SYSTEM' : 'PROJECT') as 'SYSTEM' | 'PROJECT';
    return {
      moduleIds,
      dimension,
      workspaceId: isSystemDimension ? appStore.currentOrgId : undefined,
      unclassifiedSystem: isSystemDimension && props.activeFolder === 'unclassified-system',
      projectId: isSystemDimension ? '' : currentProjectId.value,
      excludeIds: batchParams.value.excludeIds || [],
      selectAll: batchParams.value.selectAll,
      selectIds: batchParams.value.selectedIds || [],
      keyword: keyword.value,
      filter: propsRes.value.filter,
    };
  }
  // 获取父组件模块数量
  async function emitTableParams(refreshModule = false) {
    if (isAdvancedSearchMode.value) return;
    const tableParams: CaseModuleQueryParams = await initTableParams();
    const isSystemDimension = props.dimension === 'system';
    emit(
      'init',
      {
        moduleIds: tableParams.moduleIds,
        current: propsRes.value.msPagination?.current,
        pageSize: propsRes.value.msPagination?.pageSize,
        filter: propsRes.value.filter,
        projectId: isSystemDimension ? '' : currentProjectId.value,
        dimension: isSystemDimension ? 'SYSTEM' : 'PROJECT',
        workspaceId: isSystemDimension ? appStore.currentOrgId : undefined,
        unclassifiedSystem: isSystemDimension && props.activeFolder === 'unclassified-system',
        keyword: showType.value === 'list' ? keyword.value : '',
      },
      refreshModule
    );
  }

  function handleMinderSave() {
    emitTableParams(true);
  }

  async function getLoadListParams() {
    setLoadListParams(await initTableParams());
  }

  // 初始化列表
  async function initData() {
    await getLoadListParams();
    await Promise.all([loadList(), loadPageCasePersonalProgress()]);
    emitTableParams();
  }

  // 创建用例
  function caseDetail() {
    router.push({
      name: CaseManagementRouteEnum.CASE_MANAGEMENT_CASE_DETAIL,
    });
  }
  // 导入用例
  const importCaseRef = ref<InstanceType<typeof ImportCase>>();
  function importCase() {
    importCaseRef.value?.importCase();
  }
  function confirmImport() {
    emit('initModules');
    initData();
  }

  const caseSyncLoading = ref(false);
  const caseSyncJob = ref<PlanCaseSyncJob>();
  let syncGeneration = 0;
  let syncTimer: ReturnType<typeof setTimeout> | undefined;
  const syncStorageKey = () => `plan-case-sync:${useUserStore().id}:${appStore.currentProjectId}`;
  const syncProgress = computed(() => {
    const counts = caseSyncJob.value?.counts || [];
    const total = counts.reduce((n, item) => n + Number(item.total), 0);
    const finished = counts.filter((item) => item.state !== 'PENDING').reduce((n, item) => n + Number(item.total), 0);
    return `${finished}/${total}`;
  });
  const syncStateLabel = computed(
    () =>
      ({ QUEUED: '排队中', RUNNING: '同步中', SUCCEEDED: '已完成', PARTIAL_FAILED: '部分失败', CANCELLED: '已停止' }[
        caseSyncJob.value?.state || 'QUEUED'
      ])
  );

  function stopSyncMonitoring() {
    syncGeneration += 1;
    clearTimeout(syncTimer);
    caseSyncLoading.value = false;
  }

  async function monitorSyncJob(id: string) {
    stopSyncMonitoring();
    const generation = syncGeneration;
    const projectId = appStore.currentProjectId;
    const poll = async () => {
      if (generation !== syncGeneration || projectId !== appStore.currentProjectId) return;
      if (document.visibilityState !== 'visible' || !navigator.onLine) {
        syncTimer = setTimeout(poll, 3000);
        return;
      }
      try {
        const wasRunning = caseSyncJob.value && ['QUEUED', 'RUNNING'].includes(caseSyncJob.value.state);
        const job = await getPlanCaseSyncJob(id);
        if (generation !== syncGeneration || projectId !== appStore.currentProjectId) return;
        caseSyncJob.value = job;
        caseSyncLoading.value = ['QUEUED', 'RUNNING'].includes(job.state);
        if (caseSyncLoading.value) syncTimer = setTimeout(poll, 2000);
        else {
          if (wasRunning && job.state === 'SUCCEEDED') Message.success('已校准全部目标计划，页面共享数据自动保持最新');
          await initData();
        }
      } catch {
        if (generation !== syncGeneration) return;
        caseSyncLoading.value = false;
        Message.warning('暂时无法读取同步进度，稍后重新进入页面可继续查看');
      }
    };
    await poll();
  }

  function resumeSyncJob() {
    const id = localStorage.getItem(syncStorageKey());
    if (id) monitorSyncJob(id);
  }

  async function cancelSyncJob() {
    if (!caseSyncJob.value) return;
    const { id } = caseSyncJob.value;
    const generation = syncGeneration;
    const job = await cancelPlanCaseSyncJob(id);
    if (generation !== syncGeneration) return;
    stopSyncMonitoring();
    caseSyncJob.value = job;
  }

  async function retrySyncJob() {
    if (!caseSyncJob.value) return;
    const { id } = caseSyncJob.value;
    const generation = syncGeneration;
    await retryPlanCaseSyncJob(id);
    if (generation !== syncGeneration) return;
    await monitorSyncJob(id);
  }

  function handleSyncProjectCases() {
    openModal({
      type: 'warning',
      title: t('caseManagement.featureCase.syncStatus'),
      content: t('caseManagement.featureCase.syncProjectConfirm'),
      okText: t('common.confirm'),
      cancelText: t('common.cancel'),
      onBeforeOk: async () => {
        try {
          caseSyncLoading.value = true;
          const key = syncStorageKey();
          const projectId = appStore.currentProjectId;
          const job = await createPlanCaseSyncJob(projectId, crypto.randomUUID());
          localStorage.setItem(key, job.id);
          if (projectId !== appStore.currentProjectId) return;
          caseSyncJob.value = job;
          await monitorSyncJob(job.id);
        } finally {
          caseSyncLoading.value = !!caseSyncJob.value && ['QUEUED', 'RUNNING'].includes(caseSyncJob.value.state);
        }
      },
      hideCancel: false,
    });
  }

  const showDetailDrawer = ref(false);
  const caseDetailDrawerRef = ref<InstanceType<typeof CaseDetailDrawer>>();
  const activeDetailId = ref<string>('');
  const activeCaseIndex = ref<number>(0);
  const caseViewTab = ref<'list' | 'detail'>('list');
  const detailTabTitle = computed(() => t('caseManagement.featureCase.caseDetailTab'));
  const canShowCaseListTab = computed(() => hasTabVisible('FUNCTIONAL_CASE_LIST_TAB', ['PROJECT']));
  const canShowCaseDetailTab = computed(() => hasTabVisible('FUNCTIONAL_CASE_DETAIL_TAB', ['PROJECT']));

  function handleCaseViewTabChange(key: string | number) {
    if (key === 'list') {
      showDetailDrawer.value = false;
    } else if (key === 'detail' && activeDetailId.value) {
      showDetailDrawer.value = true;
    }
  }

  function onDetailVisibleChange(detailVisible: boolean) {
    // 仅在嵌入详情主动关闭时回列表，避免挂载期 v-model 抖动误切 Tab
    if (!detailVisible && caseViewTab.value === 'detail') {
      caseViewTab.value = 'list';
    }
  }

  function onDetailNavChange(payload: { id: string; index: number }) {
    activeDetailId.value = payload.id;
    activeCaseIndex.value = payload.index;
  }

  // 打开用例详情（同页 Tab，不再使用抽屉）
  function showCaseDetail(id: string, index: number) {
    if (!canShowCaseDetailTab.value) {
      return;
    }
    activeDetailId.value = id;
    activeCaseIndex.value = index;
    showDetailDrawer.value = true;
    caseViewTab.value = 'detail';
  }

  async function refreshOpenDetail() {
    if (showDetailDrawer.value && activeDetailId.value) {
      caseDetailDrawerRef.value?.refreshCurrentDetail();
    }
  }

  /** 左侧模块树切换时回到用例列表 Tab */
  function switchToListTab() {
    if (canShowCaseListTab.value) {
      caseViewTab.value = 'list';
    }
    showDetailDrawer.value = false;
  }
  const isEdit = ref<boolean>(false);
  // 编辑&复制
  function operateCase(record: CaseManagementTable, operateType: boolean) {
    // TODO 这个版本暂时调整为打开详情抽屉编辑
    isEdit.value = operateType;
    if (operateType) {
      const index = propsRes.value.data.findIndex((item) => item.id === record.id);
      showCaseDetail(record.id, index);
    } else {
      router.push({
        name: CaseManagementRouteEnum.CASE_MANAGEMENT_CASE_DETAIL,
        query: {
          id: record.id,
        },
        params: {
          mode: operateType ? 'edit' : 'copy',
        },
      });
    }
  }

  // 删除
  async function deleteCase(record: CaseManagementTable) {
    const preview = await MSR.post<{ previewId: string }>({
      url: '/ai/case-deletions/preview',
      data: { projectId: currentProjectId.value, selectIds: [record.id], selectAll: false, deleteAll: false },
    });
    router.push({ name: 'CaseDeletionConfirm', params: { id: preview.previewId } });
  }

  const moreActions: ActionsItem[] = [
    {
      label: 'common.delete',
      danger: true,
      eventTag: 'delete',
    },
  ];

  function handleMoreActionSelect(item: ActionsItem, record: CaseManagementTable) {
    if (item.eventTag === 'delete') {
      deleteCase(record);
    }
  }

  const exportType = ref<'exportExcel' | 'exportXMind'>('exportExcel');
  const showExportVisible = ref<boolean>(false);
  const exportLoading = ref(false);
  const exportOptionData = ref<MsExportDrawerMap>({});
  const isMerge = ref<boolean>(false);
  async function getCaseExportData() {
    try {
      const res = await getCaseExportConfig(currentProjectId.value);
      exportOptionData.value = res;
    } catch (error) {
      // eslint-disable-next-line no-console
      console.log(error);
    }
  }

  const reportId = ref('');
  const exportProjectId = ref('');
  let exportTimer: ReturnType<typeof setTimeout> | undefined;
  let exportPollGeneration = 0;
  let exportViewDisposed = false;
  let exportContextGeneration = 0;
  let disposeExportNotifications: (() => void) | undefined;
  let pendingExport: { signature: string; requestId: string } | undefined;
  const taskId = ref('');

  // 下载文件
  async function downloadFile(id: string, projectId = exportProjectId.value) {
    try {
      const response = await getCaseDownloadFile(projectId, id);
      if (!(response.data instanceof Blob) || /json|html/i.test(response.data.type)) {
        Message.error(t('common.exportFailed'));
        return;
      }
      const disposition = String(response.headers.get('content-disposition') || '');
      const encodedName = /filename\*=UTF-8''([^;]+)/i.exec(disposition)?.[1];
      const plainName = /filename="?([^";]+)/i.exec(disposition)?.[1];
      const fileName = encodedName || plainName || 'export.xlsx';
      downloadByteFile(response.data, decodeURIComponent(fileName));
    } catch (error) {
      Message.error(t('common.exportFailed'));
    }
  }
  // 提示：导出成功
  function showExportSuccessfulMessage(id: string, count: number, projectId = exportProjectId.value) {
    Message.success({
      content: () =>
        h('div', { class: 'flex flex-col gap-[8px] items-start' }, [
          h('div', { class: 'font-medium' }, t('common.exportSuccessful')),
          h('div', { class: 'flex items-center gap-[12px]' }, [
            h('div', t('caseManagement.featureCase.exportCaseCount', { number: count })),
            h(
              MsButton,
              {
                type: 'text',
                onClick() {
                  downloadFile(id, projectId);
                },
              },
              { default: () => t('common.downloadFile') }
            ),
          ]),
        ]),
      duration: 10000, // 10s 自动关闭
      closable: true,
    });
  }

  const isShowExportingMessage = ref(false); // 正在导出提示显示中
  const exportingMessage = ref();
  // 取消导出
  function stopExportPolling() {
    exportPollGeneration += 1;
    clearTimeout(exportTimer);
    disposeExportNotifications?.();
    disposeExportNotifications = undefined;
  }

  watch(currentProjectId, () => {
    stopSyncMonitoring();
    caseSyncJob.value = undefined;
    // A cached detail belongs to its original project, even when the route component is reused.
    showDetailDrawer.value = false;
    activeDetailId.value = '';
    activeCaseIndex.value = 0;
    caseViewTab.value = 'list';
    resetSelector();
    exportContextGeneration += 1;
    stopExportPolling();
    exportingMessage.value?.close();
    showExportVisible.value = false;
    pendingExport = undefined;
    exportLoading.value = false;
    resumeSyncJob();
  });

  async function cancelExport() {
    const generation = exportPollGeneration;
    try {
      const task = await stopCaseExport(taskId.value);
      if (exportViewDisposed || generation !== exportPollGeneration) return;
      stopExportPolling();
      exportingMessage.value?.close();
      if (task.state === 'SUCCEEDED') showExportSuccessfulMessage(task.fileId, task.count, task.projectId);
    } catch (error) {
      if (!exportViewDisposed && generation === exportPollGeneration) Message.error(t('common.exportFailed'));
    }
  }
  // 提示：正在导出
  function showExportingMessage() {
    if (isShowExportingMessage.value) return;
    isShowExportingMessage.value = true;
    exportingMessage.value = Message.loading({
      content: () =>
        h('div', { class: 'flex items-center gap-[12px]' }, [
          h('div', t('common.exporting')),
          h(
            MsButton,
            {
              type: 'text',
              onClick() {
                cancelExport();
              },
            },
            { default: () => t('common.cancel') }
          ),
        ]),
      duration: 999999999, // 一直展示，除非手动关闭
      closable: true,
      onClose() {
        isShowExportingMessage.value = false;
      },
    });
  }
  // Task state is durable; notification connectivity never gates submission.
  function startExportPolling(id: string) {
    stopExportPolling();
    const generation = exportPollGeneration;
    let delay = 3000;
    let inFlight = false;
    const poll = async () => {
      if (generation !== exportPollGeneration || inFlight) return;
      inFlight = true;
      clearTimeout(exportTimer);
      try {
        const task = await getCaseExportTask(id);
        if (generation !== exportPollGeneration) return;
        if (task.state !== 'RUNNING') {
          stopExportPolling();
          exportingMessage.value?.close();
          if (task.state === 'SUCCEEDED') {
            showExportSuccessfulMessage(task.fileId, task.count, task.projectId);
          } else if (task.state !== 'CANCELLED') {
            Message.error({ content: task.message || t('common.exportFailed'), duration: 10000, closable: true });
          }
          return;
        }
        delay = 3000;
      } catch (error) {
        // A failed read is not a failed export. Re-entering the menu also recovers server state.
        delay = Math.min(delay * 2, 10000);
      } finally {
        inFlight = false;
      }
      if (generation === exportPollGeneration) exportTimer = setTimeout(poll, delay);
    };
    disposeExportNotifications = watchCaseExportNotifications(id, exportProjectId.value, poll);
    poll();
  }

  function getConfirmFields(option: MsExportDrawerOption[], columnType: string) {
    return option
      .filter((optionItem) => optionItem.columnType === columnType)
      .map((item) => ({ id: item.key, name: item.text }));
  }
  const exportConfirm = async (option: MsExportDrawerOption[]) => {
    const projectId = currentProjectId.value;
    const contextGeneration = exportContextGeneration;
    try {
      exportLoading.value = true;
      const { selectedIds, selectAll, excludeIds } = batchParams.value;
      exportProjectId.value = currentProjectId.value;
      const params = {
        projectId: currentProjectId.value,
        selectIds: selectAll ? [] : selectedIds,
        excludeIds: excludeIds || [],
        moduleIds: props.activeFolder === 'all' ? [] : [props.activeFolder, ...props.offspringIds],
        condition: conditionParams.value,
        selectAll,
        systemFields: getConfirmFields(option, 'system'),
        customFields: getConfirmFields(option, 'custom'),
      };
      const signature = JSON.stringify({
        ...params,
        format: exportType.value,
        otherFields: getConfirmFields(option, 'other'),
        isMerge: isMerge.value,
      });
      if (!pendingExport || pendingExport.signature !== signature) {
        pendingExport = { signature, requestId: getGenerateId() };
      }
      const request = { ...params, requestId: pendingExport.requestId };
      let res;
      if (exportType.value === 'exportExcel') {
        res = await exportExcelCase({
          ...request,
          otherFields: getConfirmFields(option, 'other'),
          isMerge: isMerge.value,
        });
      } else {
        res = await exportXMindCase(request);
      }
      if (exportViewDisposed || exportContextGeneration !== contextGeneration || currentProjectId.value !== projectId)
        return;
      taskId.value = res;
      pendingExport = undefined;
      showExportingMessage();
      startExportPolling(res);
      exportLoading.value = false;
      showExportVisible.value = false;
      resetSelector();
    } catch (error) {
      if (
        !exportViewDisposed &&
        exportContextGeneration === contextGeneration &&
        currentProjectId.value === projectId
      ) {
        Message.error(t('common.exportFailed'));
      }
    } finally {
      if (!exportViewDisposed && exportContextGeneration === contextGeneration) exportLoading.value = false;
    }
  };

  async function batchExport() {
    const projectId = currentProjectId.value;
    const contextGeneration = exportContextGeneration;
    try {
      const tasks = await getRecentCaseExports(projectId);
      if (exportViewDisposed || exportContextGeneration !== contextGeneration || currentProjectId.value !== projectId)
        return;
      const active = tasks.find((task) => task.state === 'RUNNING');
      const latest = tasks[0];
      exportProjectId.value = currentProjectId.value;
      if (active) {
        taskId.value = active.taskId;
        reportId.value = active.fileId;
        showExportingMessage();
        startExportPolling(active.taskId);
      } else {
        if (latest?.state === 'SUCCEEDED') showExportSuccessfulMessage(latest.fileId, latest.count, latest.projectId);
        else if (latest?.state === 'FAILED') Message.warning(latest.message || t('common.exportFailed'));
        showExportVisible.value = true;
      }
    } catch (error) {
      if (
        !exportViewDisposed &&
        exportContextGeneration === contextGeneration &&
        currentProjectId.value === projectId
      ) {
        Message.error(t('common.exportFailed'));
      }
    }
  }

  const showEditModel = ref<boolean>(false);
  const showBatchExecResultModal = ref(false);
  const showBatchExecutorModal = ref(false);
  // 批量编辑
  function batchEdit() {
    showEditModel.value = true;
  }
  function batchEditExecResult() {
    showBatchExecResultModal.value = true;
  }
  function batchChangeExecutor() {
    showBatchExecutorModal.value = true;
  }

  const batchExecutorParams = computed(() => ({
    selectIds: batchParams.value.selectedIds || [],
    selectAll: !!batchParams.value?.selectAll,
    excludeIds: batchParams.value?.excludeIds || [],
    condition: conditionParams.value,
    projectId: currentProjectId.value,
    moduleIds: props.activeFolder === 'all' ? [] : [props.activeFolder, ...props.offspringIds],
    userId: '',
  }));

  const showBatchMoveDrawer = ref<boolean>(false);

  /**
   * 处理文件夹树节点选中事件
   */
  const selectedModuleKeys = ref<string[]>([]); // 移动文件选中节点
  const batchMoveCaseLoading = ref(false);

  const isMove = ref<boolean>(false);
  // 批量移动和复制
  async function handleCaseMoveOrCopy() {
    batchMoveCaseLoading.value = true;
    try {
      const params = {
        selectIds: batchParams.value.selectedIds || [],
        selectAll: !!batchParams.value?.selectAll,
        excludeIds: batchParams.value?.excludeIds || [],
        condition: conditionParams.value,
        projectId: currentProjectId.value,
        moduleIds: props.activeFolder === 'all' ? [] : [props.activeFolder, ...props.offspringIds],
        moduleId: selectedModuleKeys.value[0],
      };
      if (isMove.value) {
        await batchMoveToModules(params);
        groupKeyword.value = '';
        Message.success(t('caseManagement.featureCase.batchMoveSuccess'));
      } else {
        await batchCopyToModules(params);
        batchParams.value = cloneDeep(initBatchParams);
        Message.success(t('caseManagement.featureCase.batchCopySuccess'));
      }
      isMove.value = false;
      resetSelector();
      initData();
    } catch (error) {
      console.log(error);
    } finally {
      batchMoveCaseLoading.value = false;
    }
  }

  function handleMoveCaseModalCancel() {
    showBatchMoveDrawer.value = false;
    selectedModuleKeys.value = [];
    groupKeyword.value = '';
  }

  function caseNodeSelect(keys: string[]) {
    selectedModuleKeys.value = keys;
  }

  // 批量移动
  function batchMoveOrCopy() {
    showBatchMoveDrawer.value = true;
  }

  const moduleNamePath = computed(() => {
    return props.activeFolder === 'all'
      ? t('caseManagement.featureCase.allCase')
      : findNodeByKey<Record<string, any>>(caseTreeData.value, props.activeFolder, 'id')?.name;
  });
  // 获取对应模块name
  function getModules(moduleIds: string) {
    const modules = findNodePathByKey(caseTreeData.value, moduleIds, undefined, 'id');
    if (modules) {
      const moduleName = (modules || [])?.treePath.map((item: any) => item.name);
      if (moduleName.length === 1) {
        return moduleName[0];
      }
      return `/${moduleName.join('/')}`;
    }
  }

  // 批量删除
  async function batchDelete() {
    const { selectedIds, selectAll, excludeIds } = batchParams.value;
    const preview = await MSR.post<{ previewId: string }>({
      url: '/ai/case-deletions/preview',
      data: {
        projectId: currentProjectId.value,
        selectIds: selectAll ? [] : selectedIds,
        excludeIds: excludeIds || [],
        moduleIds: props.activeFolder === 'all' ? [] : [props.activeFolder, ...props.offspringIds],
        condition: conditionParams.value,
        selectAll,
        deleteAll: false,
      },
    });
    router.push({ name: 'CaseDeletionConfirm', params: { id: preview.previewId } });
  }

  const showDemandModel = ref<boolean>(false);
  const caseId = ref('');
  const modelForm = ref<DemandItem>({
    id: '',
    caseId: '', // 功能用例ID
    demandId: '', // 需求ID
    demandName: '', // 需求标题
    demandUrl: '', // 需求地址
    demandPlatform: '', // 需求所属平台
    createTime: '',
    updateTime: '',
    createUser: '',
    updateUser: '',
    children: [], // 平台下对应的需求
  });
  // 添加需求
  function addDemand() {
    showDemandModel.value = true;
  }

  const showThirdDrawer = ref<boolean>(false);
  // 关联需求
  function handleAssociatedDemand() {
    showThirdDrawer.value = true;
  }

  async function handleTableBatch(event: BatchActionParams, params: BatchActionQueryParams) {
    batchParams.value = params;
    switch (event.eventTag) {
      case 'exportExcel':
      case 'exportXMind':
        exportType.value = event.eventTag;
        batchExport();
        break;
      case 'batchEdit':
        batchEdit();
        break;
      case 'batchEditExecResult':
        batchEditExecResult();
        break;
      case 'batchChangeExecutor':
        batchChangeExecutor();
        break;
      case 'delete':
        batchDelete();
        break;
      case 'batchMoveTo':
        batchMoveOrCopy();
        isMove.value = true;
        break;
      case 'batchCopyTo':
        batchMoveOrCopy();
        isMove.value = false;
        break;
      case 'addDemand':
        addDemand();
        break;
      case 'associatedDemand':
        handleAssociatedDemand();
        break;
      default:
        break;
    }
  }

  const fetchData = async (keywordStr = '') => {
    setKeyword(keywordStr);
    await initData();
    persistCaseTableFilterState();
  };

  function successHandler() {
    batchParams.value.selectIds = [];
    batchParams.value.excludeIds = [];
    resetSelector();
    initData();
  }

  function handleCellClick(record: TableData) {
    const index = propsRes.value.data.findIndex((item) => item.id === record.id);
    isEdit.value = false;
    showCaseDetail(record.id, index);
  }

  // 创建详情
  function createCase() {
    router.push({
      name: CaseManagementRouteEnum.CASE_MANAGEMENT_CASE_DETAIL,
    });
  }

  const templateId = ref<string>(''); // 模板ID
  // 处理自定义字段列
  let customFieldsColumns: Record<string, any>[] = [];
  const tableRef = ref<InstanceType<typeof MsBaseTable> | null>(null);

  let fullColumns: MsTableColumn = [];
  // 处理自定义字段展示
  async function getDefaultFields() {
    customFieldsColumns = [];
    const result = await getCaseDefaultFields(currentProjectId.value);
    templateId.value = result.id;
    initDefaultFields.value = result.customFields;
    customFieldsColumns = initDefaultFields.value
      .filter((item: any) => !item.internal)
      .map((item: any) => {
        return {
          title: item.fieldName,
          slotName: item.fieldId as string,
          dataIndex: item.fieldId,
          showInTable: false,
          showDrag: true,
          width: 300,
        };
      });

    caseLevelFields.value = result.customFields.find(
      (item: any) => item.internal && item.internalFieldKey === 'functional_priority'
    );
    if (caseLevelColumn[0].filterConfig?.options) {
      caseLevelColumn[0].filterConfig.options = cloneDeep(unref(caseLevelFields.value?.options)) || [];
    }

    fullColumns = [
      ...firstStaticColumn,
      ...caseLevelColumn,
      ...lastStaticColumn,
      ...customFieldsColumns,
      ...operationColumn,
    ];
    await tableStore.initColumn(TableKeyEnum.CASE_MANAGEMENT_TABLE, fullColumns, 'drawer', true);
  }

  // 获取更新自定义字段参数
  function getCustomsParams(detailResult: CaseManagementTable, record: CaseManagementTable) {
    const customFieldsList = Object.keys(record).filter((item) => item.includes('rule-'));
    const customArr: { fieldId: string; value: any }[] = [];
    customFieldsList.forEach((key) => {
      record[key].forEach((it: any) => {
        customArr.push({
          fieldId: it.field,
          value: Array.isArray(it.value) ? JSON.stringify(it.value) : it.value,
        });
      });
    });

    return {
      request: {
        ...detailResult,
        customFields: customArr,
        tags: detailResult.tags,
      },
      fileList: [],
    };
  }

  // 更新自定义字段
  async function updateHandler(record: CaseManagementTable) {
    try {
      const detailResult = await getCaseDetail(record.id);
      const params = await getCustomsParams(detailResult, record);
      await updateCaseRequest(params);
      Message.success(t('common.updateSuccess'));
      initData();
    } catch (error) {
      console.log(error);
    }
  }

  // 模块树改变回调
  async function handleChangeModule(
    record: CaseManagementTable,
    value: string | number | LabelValue | Array<string | number> | LabelValue[] | undefined
  ) {
    try {
      const detailResult = await getCaseDetail(record.id);
      const params = {
        request: {
          ...detailResult,
          moduleId: value,
          customFields: getCustomMaps(detailResult),
        },
        fileList: [],
      };
      await updateCaseRequest(params);
      Message.success(t('common.updateSuccess'));
      record.showModuleTree = false;
      initData();
    } catch (error) {
      console.log(error);
    }
  }
  // 高级检索；进入高级搜索时回到「全部」，退出时保留当前模块以便树点击切列表
  const handleAdvSearch = async (filter: FilterResult, id: string, isAdvanced = false) => {
    const effectiveFilter = normalizeAdvanceFilter(filter);
    resetSelector();
    if (isAdvanced || hasValidAdvanceFilter(effectiveFilter)) {
      emit('setActiveFolder', { preserveAdvancedFilter: true });
    }
    keyword.value = '';
    setAdvanceFilter(effectiveFilter, id);
    restoredAdvancedSearchActive.value = false;
    await getLoadListParams(); // 基础筛选都清空
    await loadList();
    if (isAdvanced || hasValidAdvanceFilter(effectiveFilter)) {
      persistCaseTableFilterState();
    } else {
      clearCaseTableFilterCache();
    }
  };

  /** 点树/全部用例时：退出高级搜索并按当前模块刷新 */
  async function exitAdvancedSearchAndRefresh() {
    if (isAdvancedSearchMode.value) {
      msAdvanceFilterRef.value?.clearFilter();
      return;
    }
    await initData();
    resetSelector();
  }
  // 更新用例等级
  async function handleStatusChange(record: any) {
    try {
      const detailResult = await getCaseDetail(record.id);
      const { customFields } = detailResult;
      const customFieldsList = customFields.map((item: any) => {
        if (item.internal && item.internalFieldKey === 'functional_priority') {
          return {
            fieldId: item.fieldId,
            value: record.caseLevel,
          };
        }
        return {
          fieldId: item.fieldId,
          value: Array.isArray(item.defaultValue) ? JSON.stringify(item.defaultValue) : item.defaultValue,
        };
      });
      const params = {
        request: {
          ...detailResult,
          lastExecuteResult: record.lastExecuteResult,
          customFields: customFieldsList,
        },
        fileList: [],
      };
      await updateCaseRequest(params);
      initData();
      Message.success(t('common.updateSuccess'));
    } catch (error) {
      // eslint-disable-next-line no-console
      console.log(error);
    }
  }

  // 拖拽排序
  async function changeHandler(data: TableData[], extra: TableChangeExtra, currentData: TableData[]) {
    if (!currentData || currentData.length === 1) {
      return;
    }

    if (extra && extra.dragTarget?.id) {
      const params: DragCase = {
        projectId: currentProjectId.value,
        targetId: '', // 放置目标id
        moveMode: 'BEFORE',
        moveId: extra.dragTarget.id as string, // 拖拽id
      };
      const index = currentData.findIndex((item: any) => item.key === extra.dragTarget?.id);

      if (index > -1 && currentData[index + 1]) {
        params.moveMode = 'BEFORE';
        params.targetId = currentData[index + 1].raw.id;
      } else if (index > -1 && !currentData[index + 1]) {
        if (index > -1 && currentData[index - 1]) {
          params.moveMode = 'AFTER';
          params.targetId = currentData[index - 1].raw.id;
        }
      }
      try {
        await dragSort(params);
        Message.success(t('caseManagement.featureCase.sortSuccess'));
        initData();
      } catch (error) {
        console.log(error);
      }
    }
  }

  // 批量添加需求
  const confirmLoading = ref<boolean>(false);
  const demandRef = ref();
  async function actionDemand(param: CreateOrUpdateDemand, isContinue: boolean) {
    try {
      confirmLoading.value = true;
      const { demandPlatform, demandList } = param;
      const batchAddParams: CreateOrUpdateDemand = {
        selectIds: batchParams.value?.selectAll ? [] : batchParams.value.selectedIds,
        selectAll: !!batchParams.value?.selectAll,
        excludeIds: batchParams.value?.excludeIds || [],
        condition: conditionParams.value,
        projectId: currentProjectId.value,
        moduleIds: props.activeFolder === 'all' ? [] : [props.activeFolder, ...props.offspringIds],
        moduleId: selectedModuleKeys.value[0],
        demandPlatform,
        demandList,
      };
      await batchAssociationDemand(batchAddParams);
      if (!isContinue) {
        showDemandModel.value = false;
      }
      demandRef.value.resetForm();
      Message.success(t('common.addSuccess'));
      resetSelector();
      initData();
    } catch (error) {
      console.log(error);
    } finally {
      confirmLoading.value = false;
    }
  }

  // 批量关联需求
  const drawerLoading = ref<boolean>(false);
  async function saveThirdDemand(params: CreateOrUpdateDemand) {
    try {
      drawerLoading.value = true;
      const { demandPlatform, demandList, functionalDemandBatchRequest } = params;
      const batchAddParams: CreateOrUpdateDemand = {
        selectIds: batchParams.value?.selectAll ? [] : batchParams.value.selectedIds,
        selectAll: !!batchParams.value?.selectAll,
        excludeIds: batchParams.value?.excludeIds || [],
        projectId: currentProjectId.value,
        moduleIds: props.activeFolder === 'all' ? [] : [props.activeFolder, ...props.offspringIds],
        moduleId: selectedModuleKeys.value[0],
        demandPlatform,
        demandList,
        filter: propsRes.value.filter,
        condition: conditionParams.value,
        functionalDemandBatchRequest,
      };
      await batchAssociationDemand(batchAddParams);
      Message.success(t('caseManagement.featureCase.associatedSuccess'));
      showThirdDrawer.value = false;
      resetSelector();
      initData();
    } catch (error) {
      console.log(error);
    } finally {
      drawerLoading.value = false;
    }
  }

  // 获取三方需求
  onBeforeMount(async () => {
    if (route.query.openAi === 'Y') {
      openAI();
    }
    try {
      const result = await getCaseRelatedInfo(currentProjectId.value);
      if (result && result.platform_key) {
        platformInfo.value = { ...result };
      }
      tableBatchActions.moreAction = batchMoreActions.value;
    } catch (error) {
      console.log(error);
    }
  });

  function handleTableFilterChange(
    dataIndex: string,
    filteredValues: string[] | (string | number | boolean)[] | undefined,
    isCustomParam: boolean
  ) {
    const currentColumn = propsRes.value.columns?.find((item) => item.dataIndex === dataIndex);
    const multiple = !!(currentColumn?.filterConfig as Record<string, any> | undefined)?.multiple;
    propsEvent.value.filterChange(dataIndex, (filteredValues || []) as (string | number)[], multiple, isCustomParam);
    persistCaseTableFilterState();
    emitTableParams();
  }

  async function mountedLoad() {
    if (route.query.home) {
      propsRes.value.filter = { ...NAV_NAVIGATION[route.query.home as WorkNavValueEnum] };
    }
    await initFilter();
    await loadExecutorOptions();
    restoreCaseTableFilterState();
    await restoreAdvancedFilterDrawerState();
    await initData();
    getCaseExportData();
    if (route.query.id) {
      showCaseDetail(route.query.id as string, -1);
    }
  }

  watch(
    () => showType.value,
    (val) => {
      if (val === 'list') {
        initData();
      }
    }
  );

  watch(
    () => [props.activeFolder, props.offspringIds.join(',')] as const,
    ([val]) => {
      if (props.activeFolder === 'recycle' || !val) return;
      // 高级搜索中由 exitAdvancedSearchAndRefresh / clearFilter 驱动刷新，避免与树选择抢状态
      if (isAdvancedSearchMode.value) return;
      initData();
      resetSelector();
    }
  );

  const isActivated = computed(() => cacheStore.cacheViews.includes(RouteEnum.CASE_MANAGEMENT_CASE));
  const viewName = ref<string>('');

  onBeforeUnmount(() => {
    stopSyncMonitoring();
    exportViewDisposed = true;
    stopExportPolling();
    exportingMessage.value?.close();
    showDetailDrawer.value = false;
  });

  onMounted(() => {
    resumeSyncJob();
    // 切换菜单默认还是列表；已经在脑图的时候，刷新浏览器，保持脑图状态
    showType.value = minderStore.getShowType(MinderKeyEnum.FEATURE_CASE_MINDER);
    if (route.query.showType) {
      showType.value = route.query.showType as ShowType;
    }
    if (route.query.view) {
      setAdvanceFilter({ conditions: [], searchMode: 'AND' }, route.query.view as string);
      viewName.value = route.query.view as string;
    }
    // 父级 keep-alive 时，子组件经 v-if 销毁重建只会走 onMounted，不会走 onActivated；必须始终加载
    mountedLoad();
  });

  onActivated(() => {
    resumeSyncJob();
    if (route.query.id && activeDetailId.value !== route.query.id) {
      showCaseDetail(route.query.id as string, -1);
    }
  });

  onDeactivated(stopSyncMonitoring);

  defineExpose({
    isAdvancedSearchMode,
    emitTableParams,
    initData,
    refresh: initData,
    refreshOpenDetail,
    exitAdvancedSearchAndRefresh,
    switchToListTab,
  });
  await getDefaultFields();
</script>

<style scoped lang="less">
  .case-primary-actions {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 8px;
    margin-left: 8px;
  }
  :deep(.ms-pagination-options) {
    flex: 0 0 112px;
    margin-left: 0;
    min-width: 112px;
  }
  :deep(.ms-pagination-options .arco-select) {
    width: 112px;
    min-width: 112px;
  }
  :deep(.ms-pagination) {
    flex-wrap: wrap;
  }
  .page-header {
    @apply flex items-center justify-between;
  }
  .filter-panel {
    background: var(--color-text-n9);
    @apply mt-1 rounded-md p-3;
    .condition-text {
      color: var(--color-text-2);
    }
  }
  :deep(.param-input:not(.arco-input-focus, .arco-select-view-focus)) {
    &:not(:hover) {
      border-color: transparent !important;
      .arco-input::placeholder {
        @apply invisible;
      }
      .arco-select-view-icon {
        @apply invisible;
      }
      .arco-select-view-value {
        color: var(--color-text-brand);
      }
    }
  }
  :deep(.inline-edit-select .arco-select-view-single) {
    padding: 0 10px;
    min-height: 30px;
    border: 1px solid transparent;
    border-radius: 4px;
    color: var(--color-text-1);
    background: transparent;
    cursor: pointer;
    .arco-select-view-suffix {
      color: rgb(var(--primary-6));
      visibility: hidden;
    }
    &:hover,
    &.arco-select-view-focus {
      border-color: rgb(var(--primary-5));
      color: rgb(var(--primary-6));
      background: rgb(var(--primary-1));
      .arco-select-view-suffix {
        visibility: visible;
      }
    }
  }
  // :deep(.moduleNameClass) {
  //   box-shadow: 0 3px 14px 2px rgba(0/ 0/0 5%), 0 8px 10px 1px rgba(0/ 0/0 6%), 0 5px 5px -3px rgba(0/ 0/0 1%);
  // }
  .show-table-top-title {
    display: flex;
    flex-direction: row;
    justify-content: space-between;
  }
  .tree-dropdown {
    .arco-tree-select-tree-wrapper {
      width: 200px !important;
    }
  }
  .list-show-type {
    padding: 0;
    :deep(.arco-radio-button-content) {
      padding: 4px 6px;
    }
  }
  :deep(.arco-radio-group) {
    display: flex;
  }
  .case-list-overview {
    display: flex;
    overflow-x: auto;
    margin-top: 8px;
    padding: 6px 12px;
    min-height: 40px;
    border: 1px solid var(--color-border-2);
    border-radius: 8px;
    color: var(--color-text-2);
    background: var(--color-bg-2);
    flex-wrap: wrap;
    gap: 8px 24px;
  }
  .case-list-overview-item {
    display: flex;
    align-items: center;
    min-width: 0;
    max-width: 100%;
    font-size: 13px;
    gap: 8px;
  }
  .case-list-overview-label {
    flex: none;
    color: rgb(var(--primary-6));
  }
  .case-list-overview-content {
    display: flex;
    flex: 0 1 auto;
    gap: 6px 16px;
    min-width: 0;
  }
  .case-progress-list {
    display: flex;
    flex-direction: column;
    gap: 6px;
    min-width: 0;
  }
  .case-progress-item {
    display: flex;
    align-items: center;
    gap: 8px;
    min-width: 0;
  }
  .case-list-overview-content .case-progress-item {
    flex-wrap: nowrap;
    max-width: 100%;
  }
  .case-overview-plan-picker {
    display: inline-grid;
    align-items: center;
    overflow: hidden;
    min-width: 160px;
    flex: 0 1 auto;
    grid-template-columns: minmax(0, 1fr);
  }
  .case-overview-plan-sizer {
    padding: 0 36px 0 12px;
    font-size: 14px;
    white-space: pre;
    visibility: hidden;
    grid-area: 1 / 1;
  }
  :deep(.case-overview-plan-select) {
    grid-area: 1 / 1;
    width: 100%;
    min-width: 0;
    max-width: 100%;
    height: 32px;
  }
  .case-progress-name {
    overflow: hidden;
    max-width: 150px;
    text-overflow: ellipsis;
    white-space: nowrap;
    color: rgb(var(--primary-6));
  }
  .case-progress-percent {
    min-width: 38px;
    text-align: right;
    color: var(--color-text-2);
    flex: none;
    font-variant-numeric: tabular-nums;
  }
  .case-progress-more {
    color: var(--color-text-3);
  }
  .case-plan-progress {
    display: flex;
    overflow: hidden;
    width: 90px;
    height: 6px;
    flex: none;
    border-radius: 999px;
    background: var(--color-fill-3);
  }
  .case-plan-progress-fill {
    height: 100%;
    border-radius: inherit;
    background: rgb(var(--success-6));
  }
  .case-personal-progress {
    display: flex;
    overflow: hidden;
    width: 120px;
    height: 8px;
    border-radius: 999px;
    background: var(--color-fill-2);
  }
  .case-personal-progress-segment {
    height: 100%;
    &.is-passed {
      background: rgb(var(--success-6));
    }
    &.is-failed {
      background: rgb(var(--danger-6));
    }
    &.is-blocked {
      background: #722ed1;
    }
    &.is-skipped {
      background: rgb(var(--warning-6));
    }
    &.is-unexecuted {
      background: rgb(var(--primary-4));
    }
  }
</style>

<style scoped lang="less">
  .case-list-compact :deep(.arco-table-td) {
    height: 36px;
  }
  .case-list-compact :deep(.arco-table-cell) {
    padding: 2px 12px;
  }
  .case-list-compact :deep(.arco-table-th) {
    height: 36px;
  }
  .case-list-compact :deep(.ms-table-batch-toolbar) {
    padding: 6px 12px;
  }
</style>
