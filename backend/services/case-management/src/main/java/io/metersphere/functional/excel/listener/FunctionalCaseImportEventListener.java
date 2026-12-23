package io.metersphere.functional.excel.listener;

import com.alibaba.excel.annotation.ExcelProperty;
import com.alibaba.excel.context.AnalysisContext;
import com.alibaba.excel.event.AnalysisEventListener;
import io.metersphere.functional.constants.FunctionalCaseTypeConstants;
import io.metersphere.functional.excel.annotation.NotRequired;
import io.metersphere.functional.excel.domain.ExcelMergeInfo;
import io.metersphere.functional.excel.domain.FunctionalCaseExcelData;
import io.metersphere.functional.excel.domain.FunctionalCaseExcelDataFactory;
import io.metersphere.functional.excel.exception.CustomFieldValidateException;
import io.metersphere.functional.excel.validate.AbstractCustomFieldValidator;
import io.metersphere.functional.excel.validate.CustomFieldValidatorFactory;
import io.metersphere.functional.excel.util.CaseStepSplitUtils;
import io.metersphere.functional.request.FunctionalCaseImportRequest;
import io.metersphere.functional.service.FunctionalCaseModuleService;
import io.metersphere.functional.service.FunctionalCaseService;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.sdk.util.CommonBeanFactory;
import io.metersphere.sdk.util.JSON;
import io.metersphere.sdk.util.LogUtils;
import io.metersphere.sdk.util.Translator;
import io.metersphere.system.dto.excel.FunctionalCaseExcelValidateHelper;
import io.metersphere.system.dto.sdk.BaseTreeNode;
import io.metersphere.system.dto.sdk.SessionUser;
import io.metersphere.system.dto.sdk.TemplateCustomFieldDTO;
import io.metersphere.system.excel.domain.ExcelErrData;
import org.apache.commons.collections.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.Nullable;

import java.io.Serial;
import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * @author wx
 */
public class FunctionalCaseImportEventListener extends AnalysisEventListener<Map<Integer, String>> {

    private int sheetIndex;
    private Class excelDataClass;
    private FunctionalCaseImportRequest request;
    private Map<Integer, String> headMap;
    Map<String, TemplateCustomFieldDTO> customFieldsMap = new HashMap<>();
    private Set<ExcelMergeInfo> mergeInfoSet;
    /**
     * 所有的模块集合
     */
    private List<BaseTreeNode> moduleTree;
    private Map<String, String> excelHeadToFieldNameDic = new HashMap<>();
    /**
     * 标记下当前遍历的行是不是有合并单元格
     */
    private Boolean isMergeRow;
    /**
     * 标记下当前遍历的行是不是合并单元格的最后一行
     */
    private Boolean isMergeLastRow;
    /**
     * 存储合并单元格对应的数据，key 为重写了 compareTo 的 ExcelMergeInfo
     */
    private HashMap<ExcelMergeInfo, String> mergeCellDataMap = new HashMap<>();
    /**
     * 存储当前合并的一条完整数据，其中步骤没有合并是多行
     */
    private FunctionalCaseExcelData currentMergeData;
    private Integer firstMergeRowIndex;
    /**
     * 每隔1000条存储数据库，然后清理list ，方便内存回收
     */
    protected static final int BATCH_COUNT = 1000;
    protected List<FunctionalCaseExcelData> list = new ArrayList<>();
    protected List<ExcelErrData<FunctionalCaseExcelData>> errList = new ArrayList<>();
    /**
     * 待更新用例的集合
     */
    protected List<FunctionalCaseExcelData> updateList = new ArrayList<>();
    private static final String ERROR_MSG_SEPARATOR = ";";
    private HashMap<String, AbstractCustomFieldValidator> customFieldValidatorMap;
    private FunctionalCaseService functionalCaseService;
    private SessionUser user;
    private int successCount = 0;
    private int skippedCount = 0;
    public int getSkippedCount() { return skippedCount; }
    private int logicalCount = 0;
    private Map<String, String> pathMap = new HashMap<>();
    protected static final int TAGS_COUNT = 10;
    protected static final int TAG_LENGTH = 64;

    private AtomicLong lastPos;
    private java.util.function.BiConsumer<String,FunctionalCaseExcelData> preparedItem;
    private boolean deferWrites;
    private final Set<String> assetImportNames = new HashSet<>();
    private final List<List<FunctionalCaseExcelData>> preparedCreates = new ArrayList<>();
    private final List<List<FunctionalCaseExcelData>> preparedUpdates = new ArrayList<>();

    /** Parse/validate without holding the business write transaction. */
    public void deferWrites() { this.deferWrites = true; }

    /** Caller supplies the atomic business transaction; preserve original batch ordering. */
    public void writePrepared() {
        if (request.isAssetCatalogImport()) {
            var resolver = CommonBeanFactory.getBean(io.metersphere.functional.asset.service.CaseAssetImportIdentityResolver.class);
            resolver.lockCatalog(request);
            successCount = 0;
            for (int i = 0; i < preparedCreates.size(); i++) {
                var rows = new ArrayList<>(preparedCreates.get(i)); rows.addAll(preparedUpdates.get(i));
                var creates = new ArrayList<FunctionalCaseExcelData>();
                var updates = new ArrayList<FunctionalCaseExcelData>();
                for (var row : rows) {
                    String target = resolver.resolve(request, row.getName());
                    if (target == null) creates.add(row);
                    else if (request.isCover()) { row.setNum(target); updates.add(row); }
                    else skippedCount++;
                }
                writeBatch(creates, updates);
                successCount += creates.size() + updates.size();
            }
        } else for (int i = 0; i < preparedCreates.size(); i++) {
            writeBatch(preparedCreates.get(i), preparedUpdates.get(i));
        }
        preparedCreates.clear();
        preparedUpdates.clear();
        customFieldsMap.clear();
    }
    /** Parse through the existing validation/merge rules without writing business data. */
    public void collectPreparedItems(java.util.function.BiConsumer<String,FunctionalCaseExcelData> consumer) {
        this.preparedItem=Objects.requireNonNull(consumer);
    }

    public FunctionalCaseImportEventListener(FunctionalCaseImportRequest request, Class clazz, List<TemplateCustomFieldDTO> customFields, Set<ExcelMergeInfo> mergeInfoSet, SessionUser user, Long pos) {
        this.mergeInfoSet = mergeInfoSet;
        this.request = request;
        excelDataClass = clazz;
        //当前项目模板的自定义字段
        customFieldsMap = customFields.stream().collect(Collectors.toMap(TemplateCustomFieldDTO::getFieldName, i -> i));
        moduleTree = CommonBeanFactory.getBean(FunctionalCaseModuleService.class).getTree(request.getProjectId());
        functionalCaseService = CommonBeanFactory.getBean(FunctionalCaseService.class);
        customFieldValidatorMap = CustomFieldValidatorFactory.getValidatorMap(request.getProjectId());
        lastPos = new AtomicLong(pos);
        this.user = user;

    }

    @Override
    public void invokeHeadMap(Map<Integer, String> headMap, AnalysisContext context) {
        this.headMap = headMap;
        try {
            genExcelHeadToFieldNameDicAndGetNotRequiredFields();
        } catch (NoSuchFieldException e) {
            io.metersphere.functional.asset.service.CaseAssetOperationDiagnostics.record("IMPORT_HEADER", java.util.UUID.randomUUID().toString(), e);
        }
        formatHeadMap();
        if (headMap.values().stream().filter("前置用例"::equals).count() > 1) {
            throw new MSException("前置用例列重复，请合并后再试");
        }
        super.invokeHeadMap(headMap, context);
    }


    private Map<Integer, Map<Integer, io.metersphere.functional.excel.util.CaseAssetExcelStepMetadata.CellValue>> stepMetadata = Map.of();
    public void setStepMetadata(Map<Integer, Map<Integer, io.metersphere.functional.excel.util.CaseAssetExcelStepMetadata.CellValue>> metadata) { this.stepMetadata = metadata; }

    @Override
    public void invoke(Map<Integer, String> data, AnalysisContext analysisContext) {
        if (headMap == null) {
            throw new MSException(Translator.get("case_import_table_header_missing"));
        }

        sheetIndex = analysisContext.readSheetHolder().getSheetNo();
        Integer rowIndex = analysisContext.readRowHolder().getRowIndex();
        if (rowIndex > 100000) throw new MSException("导入表格行数超过限制，请拆分文件");
        io.metersphere.functional.excel.util.CaseAssetExcelStepMetadata.restore(data, rowIndex, stepMetadata);
        //处理合并单元格
        handleMergeData(data, rowIndex);
        if (isMergeRow && currentMergeData != null && headMap.entrySet().stream()
                .anyMatch(e -> "前置用例".equals(e.getValue()) && StringUtils.isNotBlank(data.get(e.getKey())))) {
            throw new MSException("第 " + (rowIndex + 1) + " 行请将前置用例填在合并步骤首行");
        }

        FunctionalCaseExcelData functionalCaseExcelData;
        // 读取名称列，如果该列是合并单元格，则读取多行数据后合并步骤
        if (isMergeRow) {
            if (currentMergeData == null) {
                firstMergeRowIndex = rowIndex;
                // 如果是合并单元格的首行
                functionalCaseExcelData = parseDataToModel(data);
                functionalCaseExcelData.setMergeTextDescription(new ArrayList<>() {
                    @Serial
                    private static final long serialVersionUID = -2563948462432733672L;

                    {
                        add(functionalCaseExcelData.getTextDescription());
                    }
                });
                functionalCaseExcelData.setMergeExpectedResult(new ArrayList<>() {
                    @Serial
                    private static final long serialVersionUID = 8985001651375529701L;

                    {
                        add(functionalCaseExcelData.getExpectedResult());
                    }
                });
                // 记录下数据并返回
                currentMergeData = functionalCaseExcelData;
                if (!isMergeLastRow) {
                    return;
                } else {
                    currentMergeData = null;
                }
            } else {
                // 获取存储的数据，并添加多个步骤
                currentMergeData.getMergeTextDescription()
                        .add(data.get(getTextDescriptionColIndex()));
                currentMergeData.getMergeExpectedResult()
                        .add(data.get(getExpectedResultColIndex()));
                // 是最后一行的合并单元格，保存并清空 currentMergeData，走之后的逻辑
                if (isMergeLastRow) {
                    functionalCaseExcelData = currentMergeData;
                    currentMergeData = null;
                } else {
                    return;
                }
            }
        } else {
            firstMergeRowIndex = null;
            functionalCaseExcelData = parseDataToModel(data);
        }

        if (++logicalCount > 10000) throw new MSException("单次导入最多10000条用例，请拆分文件");
        if (logicalCount % 100 == 0) io.metersphere.functional.service.FunctionalLegacyImportService.stage("PARSING", logicalCount);
        //校验数据
        buildUpdateOrErrorList(rowIndex, functionalCaseExcelData);

        if (list.size() > BATCH_COUNT || updateList.size() > BATCH_COUNT) {
            saveData();
            this.successCount += list.size() + updateList.size();
            list.clear();
            updateList.clear();
        }

    }


    @Override
    public void doAfterAllAnalysed(AnalysisContext analysisContext) {
        // 如果文件最后一行是没有内容的步骤，这里处理最后一条合并单元格的数据
        if (currentMergeData != null) {
            if (++logicalCount > 10000) throw new MSException("单次导入最多10000条用例，请拆分文件");
            buildUpdateOrErrorList(firstMergeRowIndex, currentMergeData);
        }
        io.metersphere.functional.service.FunctionalLegacyImportService.stage("WRITING", logicalCount);
        saveData();
        this.successCount += list.size() + updateList.size();
        list.clear();
        updateList.clear();
        if (!deferWrites) customFieldsMap.clear();
    }


    /**
     * 执行保存数据
     */
    private void saveData() {
        if(preparedItem!=null) {
            list.forEach(item->preparedItem.accept("CREATE",item));
            updateList.forEach(item->preparedItem.accept("UPDATE",item));
            return;
        }
        if (deferWrites) {
            preparedCreates.add(new ArrayList<>(list));
            preparedUpdates.add(new ArrayList<>(updateList));
            return;
        }
        writeBatch(list, updateList);
    }

    private void writeBatch(List<FunctionalCaseExcelData> creates, List<FunctionalCaseExcelData> updates) {
        if (CollectionUtils.isNotEmpty(creates)) {
            functionalCaseService.saveImportData(creates, request, moduleTree, customFieldsMap, pathMap, user, lastPos);
        }
        if (CollectionUtils.isNotEmpty(updates)) {
            functionalCaseService.updateImportData(updates, request, moduleTree, customFieldsMap, pathMap, user);
        }
    }


    /**
     * 构建数据
     *
     * @param rowIndex
     * @param functionalCaseExcelData
     */
    private void buildUpdateOrErrorList(Integer rowIndex, FunctionalCaseExcelData functionalCaseExcelData) {
        if (StringUtils.isNotBlank(functionalCaseExcelData.getSetupReferences())) {
            if (preparedItem == null) throw new MSException("前置关联请使用项目测试用例导入");
            String location = "工作表 " + (sheetIndex + 1)
                    + " 第 " + ((firstMergeRowIndex == null ? rowIndex : firstMergeRowIndex) + 1) + " 行";
            if (StringUtils.isBlank(functionalCaseExcelData.getName())) throw new MSException(location + "缺少业务用例名称");
            functionalCaseExcelData.setSetupLocation(location);
        }
        if (isBlankRow(functionalCaseExcelData)) {
            return;
        }
        applyImportDefaults(functionalCaseExcelData);
        StringBuilder errMsg;
        try {
            //根据excel数据实体中的javax.validation + 正则表达式来校验excel数据
            errMsg = new StringBuilder(FunctionalCaseExcelValidateHelper.validateEntity(functionalCaseExcelData));
            //自定义校验规则
            if (StringUtils.isEmpty(errMsg)) {
                validate(functionalCaseExcelData, errMsg);
            }
        } catch (NoSuchFieldException e) {
            errMsg = new StringBuilder(Translator.get("parse_data_error"));
            io.metersphere.functional.asset.service.CaseAssetOperationDiagnostics.record("IMPORT_VALIDATION", java.util.UUID.randomUUID().toString(), e);
        }

        if (StringUtils.isEmpty(errMsg)) {
            //不存在错误信息，说明可以新增或更新
            handleImportDate(functionalCaseExcelData);

        } else {
            Integer errorRowIndex = rowIndex;
            if (firstMergeRowIndex != null) {
                errorRowIndex = firstMergeRowIndex;
            }
            ExcelErrData excelErrData = new ExcelErrData(rowIndex,
                    Translator.get("number")
                            .concat(StringUtils.SPACE)
                            .concat(String.valueOf(errorRowIndex + 1)).concat(StringUtils.SPACE)
                            .concat(Translator.get("row"))
                            .concat(Translator.get("error"))
                            .concat("：")
                            .concat(errMsg.toString()));
            //错误信息
            errList.add(excelErrData);
        }

    }

    /**
     * 处理可以导入的数据
     *
     * @param functionalCaseExcelData
     */
    private void handleImportDate(FunctionalCaseExcelData functionalCaseExcelData) {
        //处理id判断是新增还是更新
        handleId(functionalCaseExcelData);
        //处理单元格
        handleSteps(functionalCaseExcelData);
    }

    /**
     * Preserve explicit TEXT content; otherwise split numbered STEP cells.
     */
    private void handleSteps(FunctionalCaseExcelData functionalCaseExcelData) {
        String assetSnapshot = functionalCaseExcelData.getTextDescription();
        if (CollectionUtils.isNotEmpty(functionalCaseExcelData.getMergeTextDescription())) assetSnapshot=functionalCaseExcelData.getMergeTextDescription().getFirst();
        if (FunctionalCaseTypeConstants.CaseEditType.TEXT.name().equals(functionalCaseExcelData.getCaseEditType())) {
            functionalCaseExcelData.setSteps("[]");
            return;
        }
        String stepsJson = getSteps(functionalCaseExcelData);
        functionalCaseExcelData.setSteps(stepsJson);

        // TEXT 全文：由拆分段拼接，保留换行；若原单元格无编号且按行拆，join 后与按行一致
        List<String> descParts;
        List<String> resParts;
        if (CollectionUtils.isNotEmpty(functionalCaseExcelData.getMergeTextDescription())
                || CollectionUtils.isNotEmpty(functionalCaseExcelData.getMergeExpectedResult())) {
            descParts = new ArrayList<>();
            resParts = new ArrayList<>();
            int size = Math.max(
                    functionalCaseExcelData.getMergeTextDescription() == null ? 0 : functionalCaseExcelData.getMergeTextDescription().size(),
                    functionalCaseExcelData.getMergeExpectedResult() == null ? 0 : functionalCaseExcelData.getMergeExpectedResult().size());
            for (int i = 0; i < size; i++) {
                String d = functionalCaseExcelData.getMergeTextDescription() != null && i < functionalCaseExcelData.getMergeTextDescription().size()
                        ? functionalCaseExcelData.getMergeTextDescription().get(i) : StringUtils.EMPTY;
                String r = functionalCaseExcelData.getMergeExpectedResult() != null && i < functionalCaseExcelData.getMergeExpectedResult().size()
                        ? functionalCaseExcelData.getMergeExpectedResult().get(i) : StringUtils.EMPTY;
                descParts.addAll(CaseStepSplitUtils.splitCell(d));
                resParts.addAll(CaseStepSplitUtils.splitCell(r));
            }
        } else {
            descParts = CaseStepSplitUtils.splitCell(functionalCaseExcelData.getTextDescription());
            resParts = CaseStepSplitUtils.splitCell(functionalCaseExcelData.getExpectedResult());
        }
        // 富文本换行
        String textDesc = CaseStepSplitUtils.joinAsText(descParts).replace("\n", "<br/>");
        String expected = CaseStepSplitUtils.joinAsText(resParts).replace("\n", "<br/>");
        functionalCaseExcelData.setTextDescription(textDesc);
        functionalCaseExcelData.setExpectedResult(expected);
        if (io.metersphere.functional.excel.util.AssetStepSnapshot.encoded(assetSnapshot)) {
            functionalCaseExcelData.setExpectedResult((String)io.metersphere.functional.excel.util.AssetStepSnapshot.decode(assetSnapshot).get("expected"));
        }

        // 默认可拆则 STEP，否则 TEXT（仅展示默认；数据已双写）
        if (StringUtils.isBlank(functionalCaseExcelData.getCaseEditType())) {
            boolean multi = descParts.size() > 1 || resParts.size() > 1
                    || (descParts.size() == 1 && StringUtils.isNotBlank(descParts.get(0)));
            // 有内容时默认 STEP，便于详情步骤表展示
            functionalCaseExcelData.setCaseEditType(
                    multi ? FunctionalCaseTypeConstants.CaseEditType.STEP.name()
                            : FunctionalCaseTypeConstants.CaseEditType.TEXT.name());
        }
    }

    private String getSteps(FunctionalCaseExcelData data) {
        List<Map<String, Object>> steps = new ArrayList<>();

        if (CollectionUtils.isNotEmpty(data.getMergeTextDescription()) || CollectionUtils.isNotEmpty(data.getMergeExpectedResult())) {
            // 如果是合并单元格，则组合多条单元格的数据
            for (int i = 0; i < data.getMergeTextDescription().size(); i++) {
                List<Map<String, Object>> rowSteps = getSingleRowSteps(data.getMergeTextDescription().get(i), data.getMergeExpectedResult().get(i), steps.size());
                steps.addAll(rowSteps);
            }
        } else {
            // 如果不是合并单元格，则直接解析单元格数据
            steps.addAll(getSingleRowSteps(data.getTextDescription(), data.getExpectedResult(), steps.size()));
        }
        return JSON.toJSONString(steps);
    }


    /**
     * 解析步骤描述。预期结果
     *
     * @param cellDesc       步骤描述
     * @param cellResult     预期结果
     * @param startStepIndex 步骤序号
     * @return
     */
    private List<Map<String, Object>> getSingleRowSteps(String cellDesc, String cellResult, Integer startStepIndex) {
        List<Map<String, Object>> steps = new ArrayList<>();

        if (io.metersphere.functional.excel.util.AssetStepSnapshot.encoded(cellDesc)) {
            var snapshot=io.metersphere.functional.excel.util.AssetStepSnapshot.decode(cellDesc);
            var descriptions=(List<?>)snapshot.get("descriptions");var results=(List<?>)snapshot.get("results");var numbers=(List<?>)snapshot.get("numbers");
            for(int i=0;i<descriptions.size();i++) {
                Map<String,Object> step=new LinkedHashMap<>();step.put("id",UUID.randomUUID().toString());step.put("num",numbers.get(i));step.put("desc",descriptions.get(i));step.put("result",results.get(i));steps.add(step);
            }
            return steps;
        }

        List<String> stepDescList = parseStepCell(cellDesc);
        List<String> stepResList = parseStepCell(cellResult);

        int index = Math.max(stepDescList.size(), stepResList.size());
        for (int i = 0; i < index; i++) {
            // 保持插入顺序，判断用例是否有相同的steps
            Map<String, Object> step = new LinkedHashMap<>();
            step.put("id", UUID.randomUUID().toString());
            step.put("num", startStepIndex + i );
            if (i < stepDescList.size()) {
                step.put("desc", stepDescList.get(i));
            } else {
                step.put("desc", StringUtils.EMPTY);
            }

            if (i < stepResList.size()) {
                step.put("result", stepResList.get(i));
            } else {
                step.put("result", StringUtils.EMPTY);
            }

            steps.add(step);
        }
        return steps;
    }


    /**
     * 解析步骤类型的单元格内容
     *
     * @param cellContent 单元格内容
     * @return 解析后的字符文本
     */
    private List<String> parseStepCell(String cellContent) {
        if (io.metersphere.functional.excel.util.AssetStepSnapshot.encoded(cellContent)) return io.metersphere.functional.excel.util.AssetStepSnapshot.parts(cellContent,"descriptions");
        return CaseStepSplitUtils.splitCell(cellContent);
    }


    /**
     * 处理新增数据集合还是更新数据集合
     *
     * @param functionalCaseExcelData
     */
    private void handleId(FunctionalCaseExcelData functionalCaseExcelData) {
        if (request.isAssetCatalogImport()) {
            if (!assetImportNames.add(StringUtils.trim(functionalCaseExcelData.getName()).toLowerCase(Locale.ROOT)))
                throw new MSException("文件内存在重复用例名称，请去重后导入");
            String target = CommonBeanFactory.getBean(io.metersphere.functional.asset.service.CaseAssetImportIdentityResolver.class)
                    .resolve(request, functionalCaseExcelData.getName());
            if (target == null) list.add(functionalCaseExcelData);
            else if (request.isCover()) { functionalCaseExcelData.setNum(target); updateList.add(functionalCaseExcelData); }
            else { skippedCount++; if (preparedItem != null) preparedItem.accept("SKIPPED", functionalCaseExcelData); }
            return;
        }
        if (StringUtils.isNotEmpty(functionalCaseExcelData.getNum())) {
            String checkResult = functionalCaseService.checkNumExist(functionalCaseExcelData.getNum(), request.getProjectId());
            if (StringUtils.isNotEmpty(checkResult)) {
                if (request.isCover()) {
                    //如果是覆盖，那么有id的需要更新
                    functionalCaseExcelData.setNum(checkResult);
                    updateList.add(functionalCaseExcelData);
                } else {
                    skippedCount++;
                    if(preparedItem!=null) preparedItem.accept("SKIPPED",functionalCaseExcelData);
                }
            } else {
                list.add(functionalCaseExcelData);
            }
        } else {
            list.add(functionalCaseExcelData);
        }
    }


    /**
     * 整行关键字段均为空则跳过
     */
    private boolean isBlankRow(FunctionalCaseExcelData data) {
        if (StringUtils.isNotBlank(data.getNum())
                || StringUtils.isNotBlank(data.getName())
                || StringUtils.isNotBlank(data.getModule())
                || StringUtils.isNotBlank(data.getPrerequisite())
                || StringUtils.isNotBlank(data.getTextDescription())
                || StringUtils.isNotBlank(data.getExpectedResult())
                || StringUtils.isNotBlank(data.getDescription())
                || StringUtils.isNotBlank(data.getTags())
                || StringUtils.isNotBlank(data.getCaseEditType())) {
            return false;
        }
        if (data.getCustomData() != null) {
            for (Object value : data.getCustomData().values()) {
                if (value != null && StringUtils.isNotBlank(value.toString())) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * 空名称/空模块回落默认值
     */
    private void applyImportDefaults(FunctionalCaseExcelData data) {
        if (StringUtils.isBlank(data.getName())) {
            data.setName(Translator.get("case.import.default.name"));
        }
        if (StringUtils.isBlank(data.getModule()) || StringUtils.equals(StringUtils.trim(data.getModule()), "/")) {
            data.setModule("/" + Translator.get("functional_case.module.default.name"));
        }
    }

    /**
     * 校验excel中的数据
     *
     * @param data
     * @param errMsg
     */
    public void validate(FunctionalCaseExcelData data, StringBuilder errMsg) {
        //模块校验
        validateModule(data, errMsg);
        //校验自定义字段
        validateCustomField(data, errMsg);
        //校验id
        validateIdExist(data, errMsg);
        //标签长度校验
        validateTags(data, errMsg);
        //执行人：邮箱 → 用户名 → 姓名
        validateExecuteUser(data, errMsg);
    }

    /**
     * 解析执行人并写入 executeUserId；填写了但无法唯一解析则记入错误。
     */
    private void validateExecuteUser(FunctionalCaseExcelData data, StringBuilder errMsg) {
        if (StringUtils.isBlank(data.getExecuteUser())) {
            data.setExecuteUserId(null);
            return;
        }
        String resolved = functionalCaseService.resolveImportExecuteUser(StringUtils.trim(data.getExecuteUser()));
        if (StringUtils.isBlank(resolved)) {
            errMsg.append(Translator.get("case.import.execute_user.not_found"))
                    .append("[")
                    .append(data.getExecuteUser())
                    .append("]")
                    .append(ERROR_MSG_SEPARATOR);
            return;
        }
        data.setExecuteUserId(resolved);
    }

    /**
     * 校验标签长度 个数
     *
     * @param data
     * @param errMsg
     */
    private void validateTags(FunctionalCaseExcelData data, StringBuilder errMsg) {
        if (StringUtils.isBlank(data.getTags())) {
            data.setTags(StringUtils.EMPTY);
            return;
        }
        List<String> tags = functionalCaseService.handleImportTags(data.getTags());
        if (tags.size() > TAGS_COUNT) {
            errMsg.append(Translator.get("tags_count"))
                    .append(ERROR_MSG_SEPARATOR);
            return;
        }
        tags.forEach(tag -> {
            if (tag.length() > TAG_LENGTH) {
                errMsg.append(Translator.get("tag_length"))
                        .append(ERROR_MSG_SEPARATOR);
            }
        });
    }


    /**
     * 校验Excel中是否有ID
     * 是否覆盖：
     * 1.覆盖：id存在则更新，id不存在则新增
     * 2.不覆盖：id存在不处理，id不存在新增
     *
     * @param data
     * @param errMsg
     */
    @Nullable
    private void validateIdExist(FunctionalCaseExcelData data, StringBuilder errMsg) {
        //当前读取的数据有ID
        if (StringUtils.isNotEmpty(data.getNum())) {
            Integer num = -1;
            try {
                num = Integer.parseInt(data.getNum());
            } catch (Exception e) {
                data.setNum(null);
                return;
            }
            if (num < 0) {
                errMsg.append(Translator.get("id_not_rightful"))
                        .append("[")
                        .append(data.getNum())
                        .append("]; ");
            }
        }
    }


    /**
     * 校验自定义字段，并记录错误提示
     * 如果填写的是自定义字段的选项值，则转换成ID保存
     *
     * @param data
     * @param errMsg
     */
    private void validateCustomField(FunctionalCaseExcelData data, StringBuilder errMsg) {
        Map<String, Object> customData = data.getCustomData();
        for (String fieldName : customData.keySet()) {
            Object value = customData.get(fieldName);
            String originFieldName = fieldName;
            TemplateCustomFieldDTO templateCustomFieldDTO = customFieldsMap.get(fieldName);
            if (templateCustomFieldDTO == null) {
                continue;
            }
            AbstractCustomFieldValidator customFieldValidator = customFieldValidatorMap.get(templateCustomFieldDTO.getType());
            try {
                customFieldValidator.validate(templateCustomFieldDTO, value.toString());
                if (customFieldValidator.isKVOption) {
                    // 这里如果填的是选项值，替换成选项ID，保存
                    customData.put(originFieldName, customFieldValidator.parse2Key(value.toString(), templateCustomFieldDTO));
                }
            } catch (CustomFieldValidateException e) {
                errMsg.append(e.getMessage().concat(ERROR_MSG_SEPARATOR));
            }
        }
    }


    /**
     * 校验模块
     *
     * @param data
     * @param errMsg
     */
    private void validateModule(FunctionalCaseExcelData data, StringBuilder errMsg) {
        if (!StringUtils.startsWith(data.getModule(), "/")) {
            data.setModule("/" + data.getModule());
        }
        String module = data.getModule();
        if (StringUtils.isNotEmpty(module)) {
            String[] nodes = module.split("/");
            //模块名不能为空
            for (int i = 0; i < nodes.length; i++) {
                if (i != 0 && StringUtils.equals(nodes[i].trim(), StringUtils.EMPTY)) {
                    errMsg.append(Translator.get("module_not_null"))
                            .append(ERROR_MSG_SEPARATOR);
                    break;
                }
            }
            //增加字数校验，每一层不能超过100个字
            for (int i = 0; i < nodes.length; i++) {
                String nodeStr = nodes[i];
                if (StringUtils.isNotEmpty(nodeStr)) {
                    if (nodeStr.trim().length() > 100) {
                        errMsg.append(Translator.get("module"))
                                .append(Translator.get("functional_case.module.length_less_than"))
                                .append("100:")
                                .append(nodeStr);
                        break;
                    }
                }
            }
        }
    }


    /**
     * 数据转换
     *
     * @param row
     * @return
     */
    private FunctionalCaseExcelData parseDataToModel(Map<Integer, String> row) {
        FunctionalCaseExcelData data = new FunctionalCaseExcelDataFactory().getFunctionalCaseExcelDataLocal();
        for (Map.Entry<Integer, String> headEntry : headMap.entrySet()) {
            Integer index = headEntry.getKey();
            String field = headEntry.getValue();
            if (StringUtils.isBlank(field)) {
                continue;
            }
            String value = StringUtils.isEmpty(row.get(index)) ? StringUtils.EMPTY : row.get(index);

            if (excelHeadToFieldNameDic.containsKey(field)) {
                field = excelHeadToFieldNameDic.get(field);
            }

            if ("前置用例".equals(field)) {
                data.setSetupReferences(value.strip());
            } else if (StringUtils.equals(field, "id")) {
                data.setName(value);
            } else if (StringUtils.equals(field, "num")) {
                data.setNum(value);
            } else if (StringUtils.equals(field, "name")) {
                data.setName(value);
            } else if (StringUtils.equals(field, "module")) {
                data.setModule(value);
            } else if (StringUtils.equals(field, "tags")) {
                data.setTags(value);
            } else if (StringUtils.equals(field, "prerequisite")) {
                data.setPrerequisite(value);
            } else if (StringUtils.equals(field, "description")) {
                data.setDescription(value);
            } else if (StringUtils.equals(field, "executeUser")) {
                data.setExecuteUser(value);
            } else if (StringUtils.equals(field, "textDescription")) {
                data.setTextDescription(value);
            } else if (StringUtils.equals(field, "expectedResult")) {
                data.setExpectedResult(value);
            } else if (StringUtils.equals(field, "caseEditType")) {
                data.setCaseEditType(value);
            } else {
                data.getCustomData().put(field, value);
            }
        }
        return data;
    }


    /**
     * 处理合并单元格
     *
     * @param data
     * @param rowIndex
     */
    private void handleMergeData(Map<Integer, String> data, Integer rowIndex) {
        isMergeRow = false;
        isMergeLastRow = false;
        if (getNameColIndex() == null) {
            throw new MSException(Translator.get("case_import_table_header_missing"));
        }
        data.keySet().forEach(col -> {
            Iterator<ExcelMergeInfo> iterator = mergeInfoSet.iterator();
            while (iterator.hasNext()) {
                ExcelMergeInfo mergeInfo = iterator.next();
                // 如果单元格的行号在合并单元格的范围之间，并且列号相等，说明该单元格是合并单元格中的一部分
                if (mergeInfo.getFirstRowIndex() <= rowIndex && rowIndex <= mergeInfo.getLastRowIndex()
                        && col.equals(mergeInfo.getFirstColumnIndex())) {
                    // 根据名称列是否是合并单元格判断是不是同一条用例
                    if (getNameColIndex().equals(col)) {
                        isMergeRow = true;
                    }
                    // 如果是合并单元格的第一个cell，则把这个单元格的数据存起来
                    if (rowIndex.equals(mergeInfo.getFirstRowIndex())) {
                        if (StringUtils.isNotBlank(data.get(col))) {
                            mergeCellDataMap.put(mergeInfo, data.get(col));
                        }
                    } else {
                        // 非第一个，获取存储的数据填充
                        String cellData = mergeCellDataMap.get(mergeInfo);
                        if (StringUtils.isNotBlank(cellData)) {
                            data.put(col, cellData);
                        }
                    }
                    // 如果合并单元格的最后一个单元格，标记下
                    if (rowIndex.equals(mergeInfo.getLastRowIndex())) {
                        // 根据名称列是否是合并单元格判断是不是同一条用例
                        if (getNameColIndex().equals(col)) {
                            isMergeLastRow = true;
                            // 清除掉上一次已经遍历完成的数据，提高查询效率
                            iterator.remove();
                            break;
                        }
                    }
                }
            }
        });
    }

    private Integer getNameColIndex() {
        return findColIndex("name");
    }

    private Integer getTextDescriptionColIndex() {
        return findColIndex("textDescription");
    }

    private Integer getExpectedResultColIndex() {
        return findColIndex("expectedResult");
    }

    private Integer findColIndex(String colName) {
        for (Integer key : headMap.keySet()) {
            if (StringUtils.equals(headMap.get(key), colName)) {
                return key;
            }
        }
        return null;
    }

    /**
     * @description: 获取注解里ExcelProperty的value
     */
    public Set<String> genExcelHeadToFieldNameDicAndGetNotRequiredFields() throws NoSuchFieldException {

        Set<String> result = new HashSet<>();
        Field field;
        Field[] fields = excelDataClass.getDeclaredFields();
        for (int i = 0; i < fields.length; i++) {
            field = excelDataClass.getDeclaredField(fields[i].getName());
            field.setAccessible(true);
            ExcelProperty excelProperty = field.getAnnotation(ExcelProperty.class);
            if (excelProperty != null) {
                StringBuilder value = new StringBuilder();
                for (String v : excelProperty.value()) {
                    value.append(v);
                }
                excelHeadToFieldNameDic.put(value.toString(), field.getName());
                // 检查是否必有的头部信息
                if (field.getAnnotation(NotRequired.class) != null) {
                    result.add(value.toString());
                }
            }
        }
        // 兼容各语言表头及旧版「ID」列
        for (io.metersphere.functional.excel.constants.FunctionalCaseImportFiled filed :
                io.metersphere.functional.excel.constants.FunctionalCaseImportFiled.values()) {
            String javaField = StringUtils.equals(filed.getValue(), "id") ? "num" : filed.getValue();
            for (String langHead : filed.getFiledLangMap().values()) {
                excelHeadToFieldNameDic.put(langHead, javaField);
            }
        }
        excelHeadToFieldNameDic.put("ID", "num");
        return result;
    }

    private void formatHeadMap() {
        for (Integer key : headMap.keySet()) {
            String name = StringUtils.trim(headMap.get(key));
            var priority = FunctionalCaseExcelData.findPriorityField(new ArrayList<>(customFieldsMap.values()));
            if (priority != null && StringUtils.equalsAny(name, "用例等级", "用例等級", "Priority", "functional_priority")) {
                headMap.put(key, priority.getFieldName());
                continue;
            }
            if (excelHeadToFieldNameDic.containsKey(name)) {
                headMap.put(key, excelHeadToFieldNameDic.get(name));
            }
        }
    }

    public List<ExcelErrData<FunctionalCaseExcelData>> getErrList() {
        return errList;
    }

    public int getSuccessCount() {
        return successCount;
    }
}
