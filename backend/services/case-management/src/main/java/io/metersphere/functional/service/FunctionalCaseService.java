package io.metersphere.functional.service;

import io.metersphere.bug.domain.BugRelationCaseExample;
import io.metersphere.bug.mapper.BugRelationCaseMapper;
import io.metersphere.functional.constants.CaseEvent;
import io.metersphere.functional.constants.CaseFileSourceType;
import io.metersphere.functional.constants.FunctionalCaseReviewStatus;
import io.metersphere.functional.constants.FunctionalCaseTypeConstants;
import io.metersphere.functional.domain.*;
import io.metersphere.functional.dto.*;
import io.metersphere.functional.excel.domain.FunctionalCaseExcelData;
import io.metersphere.functional.event.TestAssetFunctionalCaseChangedEvent;
import io.metersphere.functional.event.TestAssetCaseCopiedEvent;
import io.metersphere.functional.mapper.*;
import io.metersphere.functional.request.*;
import io.metersphere.functional.result.CaseManagementResultCode;
import io.metersphere.plan.domain.TestPlanCaseExecuteHistoryExample;
import io.metersphere.plan.domain.TestPlanConfig;
import io.metersphere.plan.domain.TestPlanFunctionalCase;
import io.metersphere.plan.domain.TestPlanFunctionalCaseExample;
import io.metersphere.plan.mapper.TestPlanCaseExecuteHistoryMapper;
import io.metersphere.plan.mapper.TestPlanConfigMapper;
import io.metersphere.plan.mapper.TestPlanFunctionalCaseMapper;
import io.metersphere.project.domain.*;
import io.metersphere.project.dto.ModuleCountDTO;
import io.metersphere.project.mapper.ExtBaseProjectVersionMapper;
import io.metersphere.project.mapper.FileAssociationMapper;
import io.metersphere.project.mapper.ProjectApplicationMapper;
import io.metersphere.project.mapper.ProjectMapper;
import io.metersphere.project.service.ProjectService;
import io.metersphere.project.service.ProjectTemplateService;
import io.metersphere.provider.BaseCaseProvider;
import io.metersphere.sdk.constants.*;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.sdk.file.FileCenter;
import io.metersphere.sdk.file.FileCopyRequest;
import io.metersphere.sdk.file.FileRepository;
import io.metersphere.sdk.util.*;
import io.metersphere.system.domain.CustomFieldOption;
import io.metersphere.system.domain.OperationHistoryExample;
import io.metersphere.system.domain.User;
import io.metersphere.system.domain.UserExample;
import io.metersphere.system.dto.OperationHistoryDTO;
import io.metersphere.system.dto.request.OperationHistoryRequest;
import io.metersphere.system.dto.sdk.*;
import io.metersphere.system.dto.sdk.request.PosRequest;
import io.metersphere.system.log.constants.OperationLogModule;
import io.metersphere.system.log.constants.OperationLogType;
import io.metersphere.system.log.dto.LogDTO;
import io.metersphere.system.log.service.OperationLogService;
import io.metersphere.system.mapper.OperationHistoryMapper;
import io.metersphere.system.mapper.UserMapper;
import io.metersphere.system.notice.constants.NoticeConstants;
import io.metersphere.system.service.*;
import io.metersphere.system.uid.IDGenerator;
import io.metersphere.system.uid.NumGenerator;
import io.metersphere.system.utils.ServiceUtils;
import io.metersphere.system.utils.SessionUtils;
import jakarta.annotation.Resource;
import org.apache.commons.collections.CollectionUtils;
import org.apache.commons.lang3.BooleanUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.ibatis.session.ExecutorType;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.SqlSessionUtils;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * @author wx
 */
@Service
@Transactional(rollbackFor = Exception.class)
public class FunctionalCaseService {
    @Resource
    private FunctionalExecutionViewService executionViewService;


    @Resource
    private ExtFunctionalCaseMapper extFunctionalCaseMapper;

    @Resource
    private FunctionalCaseMapper functionalCaseMapper;

    @Resource
    private FunctionalCaseBlobMapper functionalCaseBlobMapper;

    @Resource
    private FunctionalCaseCustomFieldService functionalCaseCustomFieldService;

    @Resource
    private FunctionalCaseAttachmentService functionalCaseAttachmentService;

    @Resource
    private ProjectTemplateService projectTemplateService;

    @Resource
    private FunctionalCaseFollowerMapper functionalCaseFollowerMapper;

    @Resource
    private CaseReviewService caseReviewService;

    @Resource
    SqlSessionFactory sqlSessionFactory;

    @Resource
    private ExtBaseProjectVersionMapper extBaseProjectVersionMapper;

    @Resource
    private FunctionalCaseModuleService functionalCaseModuleService;

    @Resource
    private CaseReviewFunctionalCaseService caseReviewFunctionalCaseService;

    @Resource
    private BaseCustomFieldService baseCustomFieldService;

    @Resource
    private BaseCaseProvider provider;

    @Resource
    private UserLoginService userLoginService;

    @Resource
    private TestPlanConfigMapper testPlanConfigMapper;

    private static final String CASE_MODULE_COUNT_ALL = "all";

    private static final String ADD_FUNCTIONAL_CASE_FILE_LOG_URL = "/functional/case/add";
    private static final String UPDATE_FUNCTIONAL_CASE_FILE_LOG_URL = "/functional/case/update";
    private static final String FUNCTIONAL_CASE_BATCH_COPY_FILE_LOG_URL = "/functional/case/batch/copy";

    private static final String CASE_TABLE = "functional_case";

    @Resource
    private FunctionalCaseDemandMapper functionalCaseDemandMapper;
    @Resource
    private ExtFunctionalCaseTestMapper extFunctionalCaseTestMapper;
    @Resource
    private BugRelationCaseMapper bugRelationCaseMapper;
    @Resource
    private FunctionalCaseRelationshipEdgeMapper functionalCaseRelationshipEdgeMapper;
    @Resource
    private CaseReviewFunctionalCaseMapper caseReviewFunctionalCaseMapper;
    @Resource
    private TestPlanFunctionalCaseMapper testPlanFunctionalCaseMapper;
    @Resource
    private BaseCustomFieldOptionService baseCustomFieldOptionService;
    @Resource
    private OperationLogService operationLogService;
    @Resource
    private FunctionalCaseCustomFieldMapper functionalCaseCustomFieldMapper;
    @Resource
    private FunctionalCaseAttachmentMapper functionalCaseAttachmentMapper;
    @Resource
    private FileAssociationMapper fileAssociationMapper;
    @Resource
    private CommonNoticeSendService commonNoticeSendService;
    @Resource
    private OperationHistoryService operationHistoryService;
    @Resource
    private UserMapper userMapper;
    @Resource
    private ProjectApplicationMapper projectApplicationMapper;
    @Resource
    private ProjectMapper projectMapper;
    @Resource
    private OperationHistoryMapper operationHistoryMapper;

    @Resource
    private CaseReviewHistoryMapper caseReviewHistoryMapper;
    @Resource
    private TestPlanCaseExecuteHistoryMapper testPlanCaseExecuteHistoryMapper;
    @Resource
    private FunctionalCaseCommentMapper functionalCaseCommentMapper;
    @Resource
    private ProjectService projectService;
    @Resource
    private FunctionalCaseNoticeService functionalCaseNoticeService;
    @Resource
    private CaseReviewLogService caseReviewLogService;;
    @Resource
    private io.metersphere.functional.hub.service.DefaultHubCaseSyncService defaultHubCaseSyncService;
    @Lazy
    @Resource
    private io.metersphere.system.edit.service.ResourceEditService resourceEditService;
    @Resource
    private ApplicationEventPublisher applicationEventPublisher;
    @Lazy
    @Resource
    private FunctionalImportEffectOutbox importEffectOutbox;

    public void publishImportedCaseAsset(String caseId, String userId) {
        FunctionalCase functionalCase = functionalCaseMapper.selectByPrimaryKey(caseId);
        if (functionalCase != null && !Boolean.TRUE.equals(functionalCase.getDeleted()))
            publishTestAssetCaseChange(functionalCase, userId, "IMPORT");
    }

    public FunctionalCase addFunctionalCase(FunctionalCaseAddRequest request, List<MultipartFile> files, String userId, String organizationId) {
        String caseId = IDGenerator.nextStr();
        //添加功能用例
        FunctionalCase functionalCase = addCase(caseId, request, userId);

        //上传文件
        List<String> uploadFileIds = StringUtils.isBlank(request.getProjectId())
                ? new ArrayList<>()
                : functionalCaseAttachmentService.uploadFile(request.getProjectId(), caseId, files, true, userId);

        //上传富文本里的文件
        if (StringUtils.isNotBlank(request.getProjectId())) {
            filterCaseDetailTmpFile(request);
            functionalCaseAttachmentService.uploadMinioFile(caseId, request.getProjectId(), request.getCaseDetailFileIds(), userId, CaseFileSourceType.CASE_DETAIL.toString());
        }

        //关联附件
        if (StringUtils.isNotBlank(request.getProjectId()) && CollectionUtils.isNotEmpty(request.getRelateFileMetaIds())) {
            functionalCaseAttachmentService.association(request.getRelateFileMetaIds(), caseId, userId, ADD_FUNCTIONAL_CASE_FILE_LOG_URL, request.getProjectId());
        }

        //处理复制时的已存在的文件
        if (CollectionUtils.isNotEmpty(request.getAttachments())) {
            copyAttachment(request, userId, uploadFileIds, caseId);
        }
        LogUtils.info("保存用例的文件操作完成");
        addCaseReviewCase(request.getReviewId(), functionalCase, userId);

        //记录日志
        FunctionalCaseHistoryLogDTO historyLogDTO = getAddLogModule(functionalCase);
        saveAddDataLog(functionalCase, new FunctionalCaseHistoryLogDTO(), historyLogDTO, userId, organizationId, OperationLogType.ADD.name(), OperationLogModule.CASE_MANAGEMENT_CASE_CASE);

        triggerHubCaseSync(request.getProjectId(), functionalCase.getId(), userId);
        if (!Boolean.TRUE.equals(functionalCase.getAiCreate())) {
            publishTestAssetCaseChange(functionalCase, userId, "MANUAL");
        }
        return functionalCase;
    }

    /** Persist with the source transaction; a retry must never be lost to a log-only hook. */
    private void triggerHubCaseSync(String projectId, String caseId, String userId) {
        importEffectOutbox.enqueue(projectId,userId,List.of(caseId),List.of(),NoticeConstants.Event.UPDATE);
    }

    private void triggerHubCaseDelete(String caseId, String userId) {
        FunctionalCase source=functionalCaseMapper.selectByPrimaryKey(caseId);
        if(source!=null)triggerHubCaseSync(source.getProjectId(),caseId,userId);
    }

    private void filterCaseDetailTmpFile(FunctionalCaseAddRequest request) {
        // 非用例上传的图片文件不处理
        if (CollectionUtils.isNotEmpty(request.getCaseDetailFileIds())) {
            request.getCaseDetailFileIds().removeIf(tmpFileId -> StringUtils.isNotBlank(request.getDescription()) && !request.getDescription().contains("/attachment/download/file/" + request.getProjectId() + "/" + tmpFileId));
            request.getCaseDetailFileIds().removeIf(tmpFileId -> StringUtils.isNotBlank(request.getTextDescription()) && !request.getTextDescription().contains("/attachment/download/file/" + request.getProjectId() + "/" + tmpFileId));
            request.getCaseDetailFileIds().removeIf(tmpFileId -> StringUtils.isNotBlank(request.getExpectedResult()) && !request.getExpectedResult().contains("/attachment/download/file/" + request.getProjectId() + "/" + tmpFileId));
            request.getCaseDetailFileIds().removeIf(tmpFileId -> StringUtils.isNotBlank(request.getPrerequisite()) && !request.getPrerequisite().contains("/attachment/download/file/" + request.getProjectId() + "/" + tmpFileId));
        }
    }

    private void copyAttachment(FunctionalCaseAddRequest request, String userId, List<String> uploadFileIds, String caseId) {
        //获取用例已经上传的文件ID
        Map<String, FunctionalCaseAttachmentDTO> attachmentDTOMap = request.getAttachments().stream().collect(Collectors.toMap(FunctionalCaseAttachmentDTO::getId, t -> t));
        List<String> attachmentFileIds = request.getAttachments().stream().filter(t -> !t.isDeleted()).map(FunctionalCaseAttachmentDTO::getId).filter(t -> !uploadFileIds.contains(t)).toList();
        if (CollectionUtils.isEmpty(attachmentFileIds)) {
            return;
        }
        FunctionalCaseAttachmentExample functionalCaseAttachmentExample = new FunctionalCaseAttachmentExample();
        functionalCaseAttachmentExample.createCriteria().andCaseIdEqualTo(caseId).andFileIdIn(attachmentFileIds);
        List<FunctionalCaseAttachment> functionalCaseAttachments = functionalCaseAttachmentMapper.selectByExample(functionalCaseAttachmentExample);

        functionalCaseAttachmentExample = new FunctionalCaseAttachmentExample();
        functionalCaseAttachmentExample.createCriteria().andCaseIdNotEqualTo(caseId).andFileIdIn(attachmentFileIds);
        List<FunctionalCaseAttachment> oldFiles = functionalCaseAttachmentMapper.selectByExample(functionalCaseAttachmentExample);
        Map<String, List<FunctionalCaseAttachment>> oldFileMap = oldFiles.stream().collect(Collectors.groupingBy(FunctionalCaseAttachment::getFileId));

        List<String> attachmentFileIdInDBs = functionalCaseAttachments.stream().map(FunctionalCaseAttachment::getFileId).toList();
        List<String> saveAttachmentFileIds = attachmentFileIds.stream().filter(t -> !attachmentFileIdInDBs.contains(t)).toList();
        FileRepository defaultRepository = FileCenter.getDefaultRepository();
        for (String saveAttachmentFileId : saveAttachmentFileIds) {
            FunctionalCaseAttachmentDTO functionalCaseAttachmentDTO = attachmentDTOMap.get(saveAttachmentFileId);
            FunctionalCaseAttachment caseAttachment = functionalCaseAttachmentService.creatAttachment(saveAttachmentFileId, functionalCaseAttachmentDTO.getFileName(), functionalCaseAttachmentDTO.getSize(), caseId, functionalCaseAttachmentDTO.getLocal(), userId);
            if (functionalCaseAttachmentDTO.getLocal()) {
                caseAttachment.setFileSource(CaseFileSourceType.ATTACHMENT.toString());
                LogUtils.info("开始复制文件");
                copyFile(request, caseId, saveAttachmentFileId, oldFileMap, functionalCaseAttachmentDTO, defaultRepository);
            }
            functionalCaseAttachmentMapper.insertSelective(caseAttachment);
        }
    }

    private void copyFile(FunctionalCaseAddRequest request, String caseId, String saveAttachmentFileId, Map<String, List<FunctionalCaseAttachment>> oldFileMap, FunctionalCaseAttachmentDTO functionalCaseAttachmentDTO, FileRepository defaultRepository) {
        List<FunctionalCaseAttachment> oldFunctionalCaseAttachments = oldFileMap.get(saveAttachmentFileId);
        if (CollectionUtils.isNotEmpty(oldFunctionalCaseAttachments)) {
            FunctionalCaseAttachment functionalCaseAttachment = oldFunctionalCaseAttachments.getFirst();
            if (functionalCaseAttachmentService.copyExecutionEvidence(request.getProjectId(), functionalCaseAttachment.getCaseId(),
                    request.getProjectId(), caseId, saveAttachmentFileId, functionalCaseAttachmentDTO.getFileName())) return;
            // 复制文件
            FileCopyRequest fileCopyRequest = new FileCopyRequest();
            fileCopyRequest.setCopyFolder(DefaultRepositoryDir.getFunctionalCaseDir(request.getProjectId(), functionalCaseAttachment.getCaseId()) + "/" + saveAttachmentFileId);
            fileCopyRequest.setCopyfileName(functionalCaseAttachmentDTO.getFileName());
            fileCopyRequest.setFileName(functionalCaseAttachmentDTO.getFileName());
            fileCopyRequest.setFolder(DefaultRepositoryDir.getFunctionalCaseDir(request.getProjectId(), caseId) + "/" + saveAttachmentFileId);
            // 将文件从上一个用例复制到当前用例资源目录
            try {
                defaultRepository.copyFile(fileCopyRequest);
            } catch (Exception e) {
                LogUtils.error("复制文件失败：{}", e);
            }
        }
    }


    /**
     * 添加用例评审和用例关联关系
     *
     * @param reviewId reviewId
     */
    private void addCaseReviewCase(String reviewId, FunctionalCase functionalCase, String userId) {
        if (StringUtils.isNotBlank(reviewId)) {
            CaseReview caseReview = caseReviewService.checkCaseReview(reviewId);
            caseReviewFunctionalCaseService.addCaseReviewFunctionalCase(functionalCase.getId(), userId, reviewId);
            caseReviewLogService.createCaseAndAssociateLog(caseReview, functionalCase, userId);
        }
    }


    /**
     * 添加功能用例
     *
     * @param request request
     */
    private FunctionalCase addCase(String caseId, FunctionalCaseAddRequest request, String userId) {
        validateWriteSteps(request.getCaseEditType(), request.getSteps());
        FunctionalCase functionalCase = new FunctionalCase();
        BeanUtils.copyBean(functionalCase, request);
        resolveWorkspaceId(functionalCase, request.getProjectId());
        functionalCase.setId(caseId);
        functionalCase.setNum(getNextNumForWorkspaceCase(request.getProjectId(), functionalCase.getWorkspaceId()));
        functionalCase.setReviewStatus(FunctionalCaseReviewStatus.UN_REVIEWED.name());
        functionalCase.setPos(getNextOrderForWorkspaceCase(request.getProjectId(), functionalCase.getWorkspaceId()));
        functionalCase.setRefId(caseId);
        functionalCase.setLastExecuteResult(ExecStatus.PENDING.name());
        functionalCase.setLatest(true);
        functionalCase.setCreateUser(userId);
        functionalCase.setUpdateUser(userId);
        functionalCase.setCreateTime(System.currentTimeMillis());
        functionalCase.setUpdateTime(System.currentTimeMillis());
        functionalCase.setVersionId(StringUtils.defaultIfBlank(request.getVersionId(), getDefaultVersionForWorkspaceCase(request.getProjectId())));
        functionalCase.setTags(request.getTags());
        functionalCase.setAiCreate(request.getAiCreate());
        functionalCaseMapper.insertSelective(functionalCase);
        //附属表
        FunctionalCaseBlob functionalCaseBlob = new FunctionalCaseBlob();
        functionalCaseBlob.setId(caseId);
        functionalCaseBlob.setSteps(StringUtils.defaultIfBlank(request.getSteps(), StringUtils.EMPTY).getBytes(StandardCharsets.UTF_8));
        functionalCaseBlob.setTextDescription(StringUtils.defaultIfBlank(request.getTextDescription(), StringUtils.EMPTY).getBytes(StandardCharsets.UTF_8));
        functionalCaseBlob.setExpectedResult(StringUtils.defaultIfBlank(request.getExpectedResult(), StringUtils.EMPTY).getBytes(StandardCharsets.UTF_8));
        functionalCaseBlob.setPrerequisite(StringUtils.defaultIfBlank(request.getPrerequisite(), StringUtils.EMPTY).getBytes(StandardCharsets.UTF_8));
        functionalCaseBlob.setDescription(StringUtils.defaultIfBlank(request.getDescription(), StringUtils.EMPTY).getBytes(StandardCharsets.UTF_8));
        functionalCaseBlobMapper.insertSelective(functionalCaseBlob);
        //保存自定义字段
        List<CaseCustomFieldDTO> customFields = request.getCustomFields();
        if (CollectionUtils.isNotEmpty(customFields)) {
            customFields = customFields.stream().distinct().collect(Collectors.toList());
            functionalCaseCustomFieldService.saveCustomField(caseId, customFields);
        }
        return functionalCase;
    }

    private void resolveWorkspaceId(FunctionalCase functionalCase, String projectId) {
        if (StringUtils.isNotBlank(functionalCase.getWorkspaceId())) {
            return;
        }
        if (StringUtils.isNotBlank(projectId)) {
            Project project = projectMapper.selectByPrimaryKey(projectId);
            if (project != null) {
                functionalCase.setWorkspaceId(project.getOrganizationId());
                return;
            }
        }
        functionalCase.setWorkspaceId(SessionUtils.getCurrentOrganizationId());
    }

    private Long getNextNumForWorkspaceCase(String projectId, String workspaceId) {
        if (StringUtils.isNotBlank(projectId)) {
            return getNextNum(projectId);
        }
        Long maxNum = extFunctionalCaseMapper.getWorkspaceMaxNum(workspaceId);
        return (maxNum == null ? 100000L : maxNum) + 1;
    }

    private Long getNextOrderForWorkspaceCase(String projectId, String workspaceId) {
        if (StringUtils.isNotBlank(projectId)) {
            return getNextOrder(projectId);
        }
        Long pos = extFunctionalCaseMapper.getWorkspacePos(workspaceId);
        return (pos == null ? 0 : pos) + ServiceUtils.POS_STEP;
    }

    private String getDefaultVersionForWorkspaceCase(String projectId) {
        if (StringUtils.isBlank(projectId)) {
            return "workspace-default";
        }
        return extBaseProjectVersionMapper.getDefaultVersion(projectId);
    }


    public Long getNextOrder(String projectId) {
        Long pos = extFunctionalCaseMapper.getPos(projectId);
        return (pos == null ? 0 : pos) + ServiceUtils.POS_STEP;
    }

    public long getNextNum(String projectId) {
        return NumGenerator.nextNum(projectId, ApplicationNumScope.CASE_MANAGEMENT);
    }


    /**
     * 查看用例获取详情
     *
     * @param functionalCaseId functionalCaseId
     * @return FunctionalCaseDetailDTO
     */
    /** Isolate failed read attempts so a malformed row cannot poison a surrounding transaction. */
    @Transactional(readOnly = true, propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW,
            timeoutString = "${ms.db.interactive-transaction-seconds:25}")
    private String manualSource(FunctionalCase item) {
        return caseLifecycleJdbc.queryForList("""
                SELECT 'MANUAL_ADJUSTMENT' FROM agent_manual_status_current
                WHERE case_id=? AND relation_id='' AND source_time <=> ? AND source_result <=> ?
                """,String.class,item.getId(),item.getLastExecuteTime(),item.getLastExecuteResult())
                .stream().findFirst().orElse(null);
    }

    public FunctionalCase agentMetadata(String id, String project) {
        FunctionalCase item = functionalCaseMapper.selectByPrimaryKey(id);
        if (item == null || !Boolean.FALSE.equals(item.getDeleted()) || !project.equals(item.getProjectId()))
            throw new MSException("用例已变更或无权访问，请重新检索");
        return item;
    }

    /** Only project-local, live PRE targets; no execution metadata is consumed by the caller. */
    public List<FunctionalCaseDetailDTO> getAgentSetupCases(String project, String source) {
        try {
            var ordered = new LinkedHashSet<String>();
            visitSetup(project, source, new HashSet<>(), ordered);
            ordered.remove(source);
            if (ordered.isEmpty()) return List.of();
            var details = getAgentCaseDetails(new ArrayList<>(ordered), project, true);
            if (!details.keySet().containsAll(ordered)) throw new MSException("前置用例不可用，请检查关联");
            return ordered.stream().map(details::get).toList();
        } catch (RuntimeException failure) {
            String trace = java.util.UUID.randomUUID().toString();
            io.metersphere.functional.asset.service.CaseAssetOperationDiagnostics.record("CASE_SETUP_READ",trace,failure);
            throw new MSException("无法读取完整前置指引，请检查权限、关联和层级。追踪号 " + trace);
        }
    }

    private void visitSetup(String project, String source, Set<String> path, LinkedHashSet<String> ordered) {
        if (ordered.contains(source)) return;
        if (path.size() > 8 || !path.add(source) || path.size()+ordered.size()>51)
            throw new MSException("前置用例存在循环或超出读取限制");
        var parents = caseLifecycleJdbc.queryForList("""
                SELECT fc.id FROM functional_case_relationship_edge edge
                LEFT JOIN functional_case fc ON fc.id=edge.target_id AND fc.project_id=? AND fc.deleted=0
                WHERE edge.source_id=? ORDER BY edge.target_id LIMIT 51
                """, String.class, project, source);
        if (parents.size()>50 || parents.contains(null)) throw new MSException("前置用例不可用");
        for (var parent : parents) visitSetup(project,parent,path,ordered);
        path.remove(source);
        ordered.add(source);
    }

    public Map<String, FunctionalCaseDetailDTO> getAgentCaseDetailsForSearch(List<String> caseIds, String projectId) {
        return getAgentCaseDetails(caseIds, projectId, true);
    }

    /** Internal, bounded projection for already-authorized Agent targets; no attachment or follow queries. */
    @Transactional(readOnly = true, timeoutString = "${ms.db.interactive-transaction-seconds:25}")
    public Map<String, FunctionalCaseDetailDTO> getAgentCaseDetails(List<String> caseIds, String projectId, boolean includeSteps) {
        if (CollectionUtils.isEmpty(caseIds)) return Map.of();
        List<String> ids = caseIds.stream().filter(StringUtils::isNotBlank).distinct().toList();
        if (ids.isEmpty()) return Map.of();
        if (ids.size() > 200) throw new MSException("单批最多读取200条用例，请分页读取");
        if (StringUtils.isBlank(projectId)) throw new MSException("读取用例必须指定已授权项目");
        FunctionalCaseExample example = new FunctionalCaseExample();
        example.createCriteria().andIdIn(ids).andProjectIdEqualTo(projectId).andDeletedEqualTo(false);
        List<FunctionalCase> cases = functionalCaseMapper.selectByExample(example);
        if (cases.size() != ids.size()) throw new MSException(CaseManagementResultCode.FUNCTIONAL_CASE_NOT_FOUND);
        Map<String, FunctionalCaseBlob> blobs = extFunctionalCaseMapper.getAgentContent(ids, includeSteps).stream()
                .collect(Collectors.toMap(FunctionalCaseBlob::getId, item -> item));
        FunctionalCaseCustomFieldExample fields = new FunctionalCaseCustomFieldExample();
        fields.createCriteria().andCaseIdIn(ids);
        Map<String, List<FunctionalCaseCustomField>> values = functionalCaseCustomFieldMapper.selectByExample(fields).stream()
                .collect(Collectors.groupingBy(FunctionalCaseCustomField::getCaseId));
        Set<String> userIds = cases.stream().map(FunctionalCase::getLastExecuteUser).filter(StringUtils::isNotBlank)
                .collect(Collectors.toSet());
        Map<String, User> users = new HashMap<>();
        if (!userIds.isEmpty()) {
            UserExample userExample = new UserExample();
            userExample.createCriteria().andIdIn(new ArrayList<>(userIds));
            userMapper.selectByExample(userExample).forEach(user -> users.put(user.getId(), user));
        }
        Map<String, TemplateDTO> templates = new HashMap<>();
        Map<String, List<CustomFieldOption>> members = new HashMap<>();
        Map<String, FunctionalCaseDetailDTO> result = new LinkedHashMap<>();
        long bytes = 0;
        for (FunctionalCase item : cases) {
            FunctionalCaseDetailDTO detail = new FunctionalCaseDetailDTO();
            BeanUtils.copyBean(detail, item);
            if (ids.size()==1) detail.setStatusSource(manualSource(item));
            FunctionalCaseBlob blob = blobs.get(item.getId());
            if (blob == null) throw new MSException("用例正文不存在，请联系管理员核对数据");
            byte[][] content = {blob.getSteps(), blob.getTextDescription(), blob.getExpectedResult(), blob.getDescription(), blob.getPrerequisite()};
            for (byte[] value : content) bytes += value == null ? 0 : value.length;
            if (bytes > 32L * 1024 * 1024) throw new MSException("用例正文过大，请减少单次读取数量");
            detail.setDescription(agentText(blob.getDescription()));
            detail.setPrerequisite(agentText(blob.getPrerequisite()));
            if (includeSteps) {
                String steps = agentText(blob.getSteps());
                List<FunctionalCaseStepDTO> parsed = parseDefinitionSteps(steps, item.getId());
                detail.setSteps(JSON.toJSONString(parsed));
                detail.setTextDescription(agentText(blob.getTextDescription()));
                detail.setExpectedResult(agentText(blob.getExpectedResult()));
            }
            User executor = users.get(item.getLastExecuteUser());
            detail.setLastExecuteUserName(executor == null ? null : executor.getName());
            String key = item.getProjectId() + ":" + item.getTemplateId();
            TemplateDTO template = templates.computeIfAbsent(key, ignored -> projectTemplateService.getTemplateDTOById(
                    item.getTemplateId(), item.getProjectId(), TemplateScene.FUNCTIONAL.name()));
            if (CollectionUtils.isNotEmpty(template.getCustomFields())) {
                // Field values/options are mutable; never share a case's values with the next case.
                List<TemplateCustomFieldDTO> custom = JSON.parseArray(JSON.toJSONString(template.getCustomFields()), TemplateCustomFieldDTO.class);
                Map<String, String> caseValues = new HashMap<>();
                values.getOrDefault(item.getId(), List.of()).forEach(value -> caseValues.put(value.getFieldId(), value.getValue()));
                for (TemplateCustomFieldDTO field : custom) {
                    if (StringUtils.equalsAnyIgnoreCase(field.getType(), CustomFieldType.MEMBER.name(), CustomFieldType.MULTIPLE_MEMBER.name()))
                        field.setOptions(members.computeIfAbsent(item.getProjectId(), projectTemplateService::getMemberOptions));
                    if (caseValues.containsKey(field.getFieldId())) {
                        field.setDefaultValue(caseValues.get(field.getFieldId()));
                        if (Translator.get("custom_field.functional_priority").equals(field.getFieldName())) detail.setFunctionalPriority(caseValues.get(field.getFieldId()));
                    }
                }
                detail.setCustomFields(custom);
            }
            result.put(item.getId(), detail);
        }
        return result;
    }

    private static String agentText(byte[] bytes) {
        return new String(bytes == null ? new byte[0] : bytes, StandardCharsets.UTF_8);
    }

    static void validateWriteSteps(String mode, String steps) {
        if (!"STEP".equals(mode) || StringUtils.isBlank(steps)) return;
        try {
            if (steps.getBytes(StandardCharsets.UTF_8).length > 8 * 1024 * 1024) throw new IllegalArgumentException();
            var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            mapper.enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
            var root = mapper.readTree(steps);
            if (root == null || !root.isArray()) throw new IllegalArgumentException();
            for (var item : root) {
                if (!item.isObject()) throw new IllegalArgumentException();
                for (String field : List.of("id", "description", "expectedResult")) {
                    var value = item.get(field);
                    if (value != null && !value.isNull() && !value.isTextual()) throw new IllegalArgumentException();
                }
            }
        } catch (Exception failure) {
            throw new MSException("用例步骤必须为有效的步骤数组，请检查格式和内容大小");
        }
    }

    static List<FunctionalCaseStepDTO> parseDefinitionSteps(String value,String caseId) {
        if(StringUtils.isBlank(value))return new ArrayList<>();
        try {
            if(!value.trim().startsWith("["))throw new IllegalArgumentException();
            var parsed=JSON.parseArray(value,FunctionalCaseStepDTO.class);
            if(parsed==null || parsed.stream().anyMatch(Objects::isNull))throw new IllegalArgumentException();
            for (int index = 0; index < parsed.size(); index++) {
                var step = parsed.get(index);
                if (StringUtils.isBlank(step.getId())) {
                    String identity = caseId + ":" + index + ":" + JSON.toJSONString(step);
                    step.setId(UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)).toString());
                }
            }
            return parsed;
        } catch(Exception failure) {
            org.slf4j.LoggerFactory.getLogger(FunctionalCaseService.class).warn("Case definition steps invalid; caseId={}",caseId);
            throw new io.metersphere.sdk.util.FunctionalCaseBlobCodec.BodyFormatException();
        }
    }

    public FunctionalCaseDetailDTO getFunctionalCaseDetail(String functionalCaseId, String userId, boolean checkDetailCount) {
        return getFunctionalCaseDetail(functionalCaseId, userId, checkDetailCount, false);
    }

    public FunctionalCaseDetailDTO getFunctionalCaseDetail(String functionalCaseId, String userId,
                                                            boolean checkDetailCount, boolean includeDeleted) {
        FunctionalCase functionalCase = includeDeleted ? functionalCaseMapper.selectByPrimaryKey(functionalCaseId)
                : checkFunctionalCase(functionalCaseId);
        if (functionalCase == null) {
            throw new MSException(CaseManagementResultCode.FUNCTIONAL_CASE_NOT_FOUND);
        }
        FunctionalCaseDetailDTO functionalCaseDetailDTO = new FunctionalCaseDetailDTO();
        BeanUtils.copyBean(functionalCaseDetailDTO, functionalCase);
        functionalCaseDetailDTO.setStatusSource(manualSource(functionalCase));
        FunctionalCaseBlob caseBlob = functionalCaseBlobMapper.selectByPrimaryKey(functionalCaseId);
        if(caseBlob==null)throw new MSException("用例正文不存在，请联系管理员核对数据");
        String caseDetailSteps = new String(caseBlob.getSteps() == null ? new byte[0] : caseBlob.getSteps(), StandardCharsets.UTF_8);
        if (StringUtils.isNotBlank(caseDetailSteps)) {
            List<FunctionalCaseStepDTO> newCaseSteps = parseDefinitionSteps(caseDetailSteps,functionalCaseId);
            functionalCaseDetailDTO.setSteps(JSON.toJSONString(newCaseSteps));
        } else {
            functionalCaseDetailDTO.setSteps(JSON.toJSONString(Collections.emptyList()));
        }


        functionalCaseDetailDTO.setTextDescription(new String(caseBlob.getTextDescription() == null ? new byte[0] : caseBlob.getTextDescription(), StandardCharsets.UTF_8));
        functionalCaseDetailDTO.setExpectedResult(new String(caseBlob.getExpectedResult() == null ? new byte[0] : caseBlob.getExpectedResult(), StandardCharsets.UTF_8));
        functionalCaseDetailDTO.setPrerequisite(new String(caseBlob.getPrerequisite() == null ? new byte[0] : caseBlob.getPrerequisite(), StandardCharsets.UTF_8));
        functionalCaseDetailDTO.setDescription(new String(caseBlob.getDescription() == null ? new byte[0] : caseBlob.getDescription(), StandardCharsets.UTF_8));

        //模板校验 获取自定义字段
        checkTemplateCustomField(functionalCaseDetailDTO, functionalCase);

        //是否关注用例
        Boolean isFollow = checkIsFollowCase(functionalCase.getId(), userId);
        functionalCaseDetailDTO.setFollowFlag(isFollow);

        //获取附件信息
        functionalCaseAttachmentService.getAttachmentInfo(functionalCaseDetailDTO);

        List<ProjectVersion> versions = extBaseProjectVersionMapper.getVersionByIds(List.of(functionalCaseDetailDTO.getVersionId()));
        if (CollectionUtils.isNotEmpty(versions)) {
            functionalCaseDetailDTO.setVersionName(versions.getFirst().getName());
        }


        //模块名称
        handDTO(functionalCaseDetailDTO);

        if (checkDetailCount) {
            //处理已关联需求数量/缺陷数量/用例数量
            handleCount(functionalCaseDetailDTO);
        }

        executionViewService.enrich(functionalCaseDetailDTO);
        return functionalCaseDetailDTO;

    }

    /**
     * 处理返回对象的相关属性
     *
     * @param functionalCaseDetailDTO functionalCaseDetailDTO
     */
    private void handDTO(FunctionalCaseDetailDTO functionalCaseDetailDTO) {
        String name = functionalCaseModuleService.getModuleName(functionalCaseDetailDTO.getModuleId());
        functionalCaseDetailDTO.setModuleName(name);

        User user = userMapper.selectByPrimaryKey(functionalCaseDetailDTO.getCreateUser());
        if (user != null) functionalCaseDetailDTO.setCreateUserName(user.getName());
        if (StringUtils.isNotBlank(functionalCaseDetailDTO.getExecuteUser())) {
            User executeUser = userMapper.selectByPrimaryKey(functionalCaseDetailDTO.getExecuteUser());
            if (executeUser != null) {
                functionalCaseDetailDTO.setExecuteUserName(executeUser.getName());
            }
        }
        if (StringUtils.isNotBlank(functionalCaseDetailDTO.getLastExecuteUser())) {
            User lastExecuteUser = userMapper.selectByPrimaryKey(functionalCaseDetailDTO.getLastExecuteUser());
            if (lastExecuteUser != null) {
                functionalCaseDetailDTO.setLastExecuteUserName(lastExecuteUser.getName());
            }
        }
    }

    private void handleCount(FunctionalCaseDetailDTO functionalCaseDetailDTO) {
        //获取已关联需求数量
        FunctionalCaseDemandExample functionalCaseDemandExample = new FunctionalCaseDemandExample();
        functionalCaseDemandExample.createCriteria().andCaseIdEqualTo(functionalCaseDetailDTO.getId());
        functionalCaseDetailDTO.setDemandCount((int) functionalCaseDemandMapper.countByExample(functionalCaseDemandExample));
        //获取已关联用例数量
        Integer otherCaseCount = extFunctionalCaseTestMapper.getOtherCaseCount(functionalCaseDetailDTO.getId());
        int setupCount = caseLifecycleJdbc.queryForObject("""
                SELECT COUNT(*) FROM functional_case_relationship_edge e
                JOIN functional_case s ON s.id=e.source_id
                JOIN functional_case t ON t.id=e.target_id AND t.project_id=s.project_id AND t.deleted=0
                WHERE e.source_id=?
                """, Integer.class, functionalCaseDetailDTO.getId());
        functionalCaseDetailDTO.setCaseCount(otherCaseCount + setupCount);
        //获取已关联缺陷数量
        BugRelationCaseExample bugRelationCaseExample = new BugRelationCaseExample();
        bugRelationCaseExample.createCriteria().andCaseIdEqualTo(functionalCaseDetailDTO.getId());
        functionalCaseDetailDTO.setBugCount((int) bugRelationCaseMapper.countByExample(bugRelationCaseExample));
        //获取已关联依赖关系数量
        FunctionalCaseRelationshipEdgeExample relationshipEdgeExample = new FunctionalCaseRelationshipEdgeExample();
        relationshipEdgeExample.createCriteria()
                .andSourceIdEqualTo(functionalCaseDetailDTO.getId());
        relationshipEdgeExample.or(
                relationshipEdgeExample.createCriteria()
                        .andTargetIdEqualTo(functionalCaseDetailDTO.getId())
        );
        functionalCaseDetailDTO.setRelateEdgeCount((int) functionalCaseRelationshipEdgeMapper.countByExample(relationshipEdgeExample));
        //获取已关联用例评审数量
        CaseReviewFunctionalCaseExample caseReviewFunctionalCaseExample = new CaseReviewFunctionalCaseExample();
        caseReviewFunctionalCaseExample.createCriteria().andCaseIdEqualTo(functionalCaseDetailDTO.getId());
        functionalCaseDetailDTO.setCaseReviewCount((int) caseReviewFunctionalCaseMapper.countByExample(caseReviewFunctionalCaseExample));
        //获取已关联测试计划数量
        TestPlanFunctionalCaseExample testPlanFunctionalCaseExample = new TestPlanFunctionalCaseExample();
        testPlanFunctionalCaseExample.createCriteria().andFunctionalCaseIdEqualTo(functionalCaseDetailDTO.getId());
        List<TestPlanFunctionalCase> testPlanFunctionalCases = testPlanFunctionalCaseMapper.selectByExample(testPlanFunctionalCaseExample);
        if (CollectionUtils.isNotEmpty(testPlanFunctionalCases)) {
            Map<String, List<TestPlanFunctionalCase>> planMap = testPlanFunctionalCases.stream().collect(Collectors.groupingBy(TestPlanFunctionalCase::getTestPlanId));
            functionalCaseDetailDTO.setTestPlanCount(planMap.size());
        } else {
            functionalCaseDetailDTO.setTestPlanCount(0);
        }

        //获取评论总数量数量
        List<OptionDTO> commentList = new ArrayList<>();
        FunctionalCaseCommentExample functionalCaseCommentExample = new FunctionalCaseCommentExample();
        functionalCaseCommentExample.createCriteria().andCaseIdEqualTo(functionalCaseDetailDTO.getId());
        long caseComment = functionalCaseCommentMapper.countByExample(functionalCaseCommentExample);
        OptionDTO caseOption = new OptionDTO();
        caseOption.setId("caseComment");
        caseOption.setName(String.valueOf(caseComment));
        commentList.add(0, caseOption);
        CaseReviewHistoryExample caseReviewHistoryExample = new CaseReviewHistoryExample();
        caseReviewHistoryExample.createCriteria().andCaseIdEqualTo(functionalCaseDetailDTO.getId());
        long reviewComment = caseReviewHistoryMapper.countByExample(caseReviewHistoryExample);
        OptionDTO reviewOption = new OptionDTO();
        reviewOption.setId("reviewComment");
        reviewOption.setName(String.valueOf(reviewComment));
        commentList.add(1, reviewOption);
        //获取关联测试计划的执行评论数量
        TestPlanCaseExecuteHistoryExample testPlanCaseExecuteHistoryExample = new TestPlanCaseExecuteHistoryExample();
        testPlanCaseExecuteHistoryExample.createCriteria().andCaseIdEqualTo(functionalCaseDetailDTO.getId());
        long testPlanExecuteComment = testPlanCaseExecuteHistoryMapper.countByExample(testPlanCaseExecuteHistoryExample);
        OptionDTO executeOption = new OptionDTO();
        executeOption.setId("executiveComment");
        executeOption.setName(String.valueOf(testPlanExecuteComment));
        commentList.add(2, executeOption);
        functionalCaseDetailDTO.setCommentList(commentList);
        long commentCount = caseComment + reviewComment + testPlanExecuteComment;
        functionalCaseDetailDTO.setCommentCount((int) commentCount);
        //获取变更历史数量数量
        OperationHistoryExample operationHistoryExample = new OperationHistoryExample();
        List<String> types = List.of(OperationLogType.ADD.name(), OperationLogType.IMPORT.name(), OperationLogType.UPDATE.name());
        operationHistoryExample.createCriteria().andSourceIdEqualTo(functionalCaseDetailDTO.getId()).andModuleEqualTo(OperationLogModule.CASE_MANAGEMENT_CASE_CASE).andTypeIn(types);
        functionalCaseDetailDTO.setHistoryCount((int) operationHistoryMapper.countByExample(operationHistoryExample));

    }


    private Boolean checkIsFollowCase(String caseId, String userId) {
        FunctionalCaseFollowerExample example = new FunctionalCaseFollowerExample();
        example.createCriteria().andCaseIdEqualTo(caseId).andUserIdEqualTo(userId);
        return functionalCaseFollowerMapper.countByExample(example) > 0;
    }


    /**
     * 校验用例是否存在
     *
     * @param functionalCaseId functionalCaseId
     * @return FunctionalCase
     */
    private FunctionalCase checkFunctionalCase(String functionalCaseId) {
        FunctionalCaseExample functionalCaseExample = new FunctionalCaseExample();
        functionalCaseExample.createCriteria().andIdEqualTo(functionalCaseId).andDeletedEqualTo(false);
        List<FunctionalCase> functionalCases = functionalCaseMapper.selectByExample(functionalCaseExample);
        if (CollectionUtils.isEmpty(functionalCases)) {
            throw new MSException(CaseManagementResultCode.FUNCTIONAL_CASE_NOT_FOUND);
        }
        return functionalCases.getFirst();
    }


    /**
     * 获取模板自定义字段
     *
     * @param functionalCase functionalCase
     */
    private void checkTemplateCustomField(FunctionalCaseDetailDTO functionalCaseDetailDTO, FunctionalCase functionalCase) {
        TemplateDTO templateDTO = projectTemplateService.getTemplateDTOById(functionalCase.getTemplateId(), functionalCase.getProjectId(), TemplateScene.FUNCTIONAL.name());
        if (CollectionUtils.isNotEmpty(templateDTO.getCustomFields())) {
            List<TemplateCustomFieldDTO> customFields = templateDTO.getCustomFields();
            List<String> fieldIds = customFields.stream().map(TemplateCustomFieldDTO::getFieldId).distinct().toList();
            FunctionalCaseCustomFieldExample example = new FunctionalCaseCustomFieldExample();
            example.createCriteria().andCaseIdEqualTo(functionalCase.getId()).andFieldIdIn(fieldIds);
            List<FunctionalCaseCustomField> functionalCaseCustomFields = functionalCaseCustomFieldMapper.selectByExample(example);
            Map<String, FunctionalCaseCustomField> customFieldMap = functionalCaseCustomFields.stream().collect(Collectors.toMap(FunctionalCaseCustomField::getFieldId, t -> t));
            List<CustomFieldOption> memberCustomOption = projectTemplateService.getMemberOptions(functionalCase.getProjectId());
            customFields.forEach(item -> {
                if (StringUtils.equalsAnyIgnoreCase(item.getType(), CustomFieldType.MEMBER.name(), CustomFieldType.MULTIPLE_MEMBER.name())) {
                    item.setOptions(memberCustomOption);
                }
                FunctionalCaseCustomField caseCustomField = customFieldMap.get(item.getFieldId());
                Optional.ofNullable(caseCustomField).ifPresentOrElse(customField -> {
                    item.setDefaultValue(customField.getValue());
                    if (Translator.get("custom_field.functional_priority").equals(item.getFieldName())) {
                        functionalCaseDetailDTO.setFunctionalPriority(customField.getValue());
                    }
                }, () -> {
                });
            });

            functionalCaseDetailDTO.setCustomFields(customFields);
        }
    }



    /**
     * 更新用例 基本信息
     *
     * @param request request
     * @param files   files
     * @param userId  userId
     * @return FunctionalCase
     */
    public FunctionalCase updateFunctionalCase(FunctionalCaseEditRequest request, List<MultipartFile> files, String userId) {
        FunctionalCase checked = checkFunctionalCase(request.getId());
        FunctionalCaseBlob functionalCaseBlob = functionalCaseBlobMapper.selectByPrimaryKey(request.getId());

        //对于用例模块的变更，同一用例的其他版本用例也需要变更
        if (!StringUtils.equals(checked.getModuleId(), request.getModuleId())) {
            updateFunctionalCaseModule(checked.getRefId(), request.getModuleId());
        }

        //基本信息
        FunctionalCase functionalCase = new FunctionalCase();
        BeanUtils.copyBean(functionalCase, request);
        updateCase(request, userId, functionalCase, checked);

        //处理删除文件id
        if (CollectionUtils.isNotEmpty(request.getDeleteFileMetaIds())) {
            functionalCaseAttachmentService.deleteCaseAttachment(request.getDeleteFileMetaIds(), request.getId(), request.getProjectId(), userId);
        }

        //处理取消关联文件id
        if (CollectionUtils.isNotEmpty(request.getUnLinkFilesIds())) {
            functionalCaseAttachmentService.unAssociation(request.getId(), request.getUnLinkFilesIds(), UPDATE_FUNCTIONAL_CASE_FILE_LOG_URL, userId, request.getProjectId());
        }

        //上传新文件
        functionalCaseAttachmentService.uploadFile(request.getProjectId(), request.getId(), files, true, userId);

        //上传富文本文件
        functionalCaseAttachmentService.uploadMinioFile(request.getId(), request.getProjectId(), request.getCaseDetailFileIds(), userId, CaseFileSourceType.CASE_DETAIL.toString());

        //关联新附件
        if (CollectionUtils.isNotEmpty(request.getRelateFileMetaIds())) {
            functionalCaseAttachmentService.association(request.getRelateFileMetaIds(), request.getId(), userId, UPDATE_FUNCTIONAL_CASE_FILE_LOG_URL, request.getProjectId());
        }

        //处理评审状态
        handleReviewStatus(request, functionalCaseBlob, checked.getName(), userId);

        triggerHubCaseSync(request.getProjectId(), request.getId(), userId);
        publishTestAssetCaseChange(functionalCaseMapper.selectByPrimaryKey(request.getId()), userId, null);
        return functionalCase;

    }

    private void publishTestAssetCaseChange(FunctionalCase functionalCase, String userId, String creationSource) {
        if (functionalCase == null || StringUtils.isBlank(functionalCase.getProjectId())) {
            return;
        }
        FunctionalCaseBlob blob = functionalCaseBlobMapper.selectByPrimaryKey(functionalCase.getId());
        Map<String, Object> caseContent = new LinkedHashMap<>();
        caseContent.put("caseId", functionalCase.getId());
        caseContent.put("refId", functionalCase.getRefId());
        caseContent.put("name", functionalCase.getName());
        caseContent.put("moduleId", functionalCase.getModuleId());
        caseContent.put("templateId", functionalCase.getTemplateId());
        caseContent.put("versionId", functionalCase.getVersionId());
        caseContent.put("tags", functionalCase.getTags());
        caseContent.put("caseEditType", functionalCase.getCaseEditType());
        Map<String, Object> snapshot = new LinkedHashMap<>();
        // Runtime execution status and timestamps must not create false content versions.
        snapshot.put("case", caseContent);
        snapshot.put("prerequisite", blobText(blob == null ? null : blob.getPrerequisite()));
        snapshot.put("steps", blobText(blob == null ? null : blob.getSteps()));
        snapshot.put("textDescription", blobText(blob == null ? null : blob.getTextDescription()));
        snapshot.put("expectedResult", blobText(blob == null ? null : blob.getExpectedResult()));
        snapshot.put("description", blobText(blob == null ? null : blob.getDescription()));
        applicationEventPublisher.publishEvent(new TestAssetFunctionalCaseChangedEvent(
                functionalCase, JSON.toJSONString(snapshot), userId, creationSource));
    }

    public void publishImportedAssetCase(String sourceProjectId, String sourceAssetId,
                                         String targetCaseId, String userId) {
        FunctionalCase target = functionalCaseMapper.selectByPrimaryKey(targetCaseId);
        if (target == null) return;
        publishTestAssetCaseChange(target, userId, "IMPORT");
        applicationEventPublisher.publishEvent(new TestAssetCaseCopiedEvent(
                sourceProjectId, sourceAssetId, target.getProjectId(),
                StringUtils.defaultIfBlank(target.getRefId(), target.getId()), userId));
    }

    private String blobText(byte[] value) {
        return value == null ? StringUtils.EMPTY : new String(value, StandardCharsets.UTF_8);
    }

    private void handleReviewStatus(FunctionalCaseEditRequest request, FunctionalCaseBlob blob, String name, String userId) {
        caseReviewFunctionalCaseService.reReviewedCase(request, blob, name, userId);
    }


    /**
     * 多版本所属模块更新处理
     *
     * @param refId    refId
     * @param moduleId moduleId
     */
    private void updateFunctionalCaseModule(String refId, String moduleId) {
        extFunctionalCaseMapper.updateFunctionalCaseModule(refId, moduleId);
    }


    private void updateCase(FunctionalCaseEditRequest request, String userId, FunctionalCase functionalCase, FunctionalCase oldCase) {
        validateWriteSteps(StringUtils.defaultIfBlank(request.getCaseEditType(), oldCase.getCaseEditType()), request.getSteps());
        long now = System.currentTimeMillis();
        functionalCase.setUpdateUser(userId);
        functionalCase.setUpdateTime(now);
        boolean execResultChanged = request.getLastExecuteResult() != null
                && !StringUtils.equals(request.getLastExecuteResult(), oldCase.getLastExecuteResult());
        if (execResultChanged) {
            if (StringUtils.isNotBlank(request.getLastExecuteResult())) {
                functionalCase.setLastExecuteUser(userId);
                functionalCase.setLastExecuteTime(now);
            }
        }
        //更新用例
        functionalCaseMapper.updateByPrimaryKeySelective(functionalCase);
        if (execResultChanged && StringUtils.isBlank(request.getLastExecuteResult())) {
            extFunctionalCaseMapper.clearExecutionByCaseIds(List.of(request.getId()));
        }
        //更新附属表信息
        FunctionalCaseBlob functionalCaseBlob = new FunctionalCaseBlob();
        functionalCaseBlob.setId(request.getId());
        boolean hasUpdate = false;
        if (request.getSteps() != null) {
            hasUpdate = true;
            functionalCaseBlob.setSteps(StringUtils.defaultIfEmpty(request.getSteps(), StringUtils.EMPTY).getBytes(StandardCharsets.UTF_8));
        }
        if (request.getTextDescription() != null) {
            hasUpdate = true;
            functionalCaseBlob.setTextDescription(StringUtils.defaultIfEmpty(request.getTextDescription(), StringUtils.EMPTY).getBytes(StandardCharsets.UTF_8));
        }
        if (request.getExpectedResult() != null) {
            hasUpdate = true;
            functionalCaseBlob.setExpectedResult(StringUtils.defaultIfEmpty(request.getExpectedResult(), StringUtils.EMPTY).getBytes(StandardCharsets.UTF_8));
        }
        if (request.getPrerequisite() != null) {
            hasUpdate = true;
            functionalCaseBlob.setPrerequisite(StringUtils.defaultIfEmpty(request.getPrerequisite(), StringUtils.EMPTY).getBytes(StandardCharsets.UTF_8));
        }
        if (request.getDescription() != null) {
            hasUpdate = true;
            functionalCaseBlob.setDescription(StringUtils.defaultIfEmpty(request.getDescription(), StringUtils.EMPTY).getBytes(StandardCharsets.UTF_8));
        }
        if (hasUpdate) {
            functionalCaseBlobMapper.updateByPrimaryKeyWithBLOBs(functionalCaseBlob);
        }
        //更新自定义字段
        List<CaseCustomFieldDTO> customFields = request.getCustomFields();
        if (CollectionUtils.isNotEmpty(customFields)) {
            customFields = customFields.stream().distinct().collect(Collectors.toList());
            functionalCaseCustomFieldService.updateCustomField(request.getId(), customFields);
        }
        // 用例库执行结果 → 同步到所有关联的测试计划用例（评审不改）
        if (execResultChanged) {
            syncAssociatedPlanCaseExec(List.of(request.getId()), request.getLastExecuteResult(),
                    StringUtils.isBlank(request.getLastExecuteResult()) ? null : userId,
                    StringUtils.isBlank(request.getLastExecuteResult()) ? null : now);
        }
    }

    /**
     * 用例库执行状态同步到测试计划关联行（同一 functional_case_id 的全部关联）
     */
    /** Publish a personal execution without modifying authoring steps; caller owns the transaction and authorization. */
    public void publishPersonalExecution(String projectId,String caseId,String submissionId,String result,String userId,long now) {
        if(!java.util.Set.of("SUCCESS","ERROR","BLOCKED","PENDING","SKIP").contains(result))throw new MSException("AGENT_VALIDATION_ERROR");
        if(caseLifecycleJdbc.update("UPDATE functional_case SET last_execute_result=?,last_execute_user=?,last_execute_time=?,update_time=GREATEST(COALESCE(update_time,0)+1,?) WHERE id=? AND project_id=? AND deleted=0",result,userId,now,now,caseId,projectId)!=1)
            throw new MSException("VERSION_CONFLICT");
        caseLifecycleJdbc.update("INSERT INTO agent_case_current_execution(case_id,submission_id,execute_time) VALUES (?,?,?) ON DUPLICATE KEY UPDATE submission_id=VALUES(submission_id),execute_time=VALUES(execute_time)",caseId,submissionId,now);
        caseLifecycleJdbc.update("UPDATE test_plan_functional_case pc JOIN test_plan p ON p.id=pc.test_plan_id SET pc.last_exec_result=?,pc.last_exec_time=?,pc.execute_user=? WHERE pc.functional_case_id=? AND p.status<>'ARCHIVED'",result,now,userId,caseId);
        importEffectOutbox.enqueue(projectId,userId,List.of(caseId),List.of(),"UPDATE");
    }

    public void syncAssociatedPlanCaseExec(List<String> caseIds, String lastExecResult, String executeUser) {
        syncAssociatedPlanCaseExec(caseIds, lastExecResult, executeUser, System.currentTimeMillis());
    }

    public void clearPersonalExecutionReference(List<String> caseIds,Long time) {
        if(caseIds==null||caseIds.isEmpty())return;
        var rows=caseIds.stream().map(id->new Object[]{id,time==null?0L:time}).toList();
        caseLifecycleJdbc.batchUpdate("INSERT INTO agent_case_current_execution(case_id,submission_id,execute_time) VALUES (?,'',?) ON DUPLICATE KEY UPDATE submission_id='',execute_time=VALUES(execute_time)",rows);
    }

    private void syncAssociatedPlanCaseExec(List<String> caseIds, String lastExecResult, String executeUser, Long now) {
        if (CollectionUtils.isEmpty(caseIds)) {
            return;
        }
        clearPersonalExecutionReference(caseIds,now);
        extFunctionalCaseMapper.syncPlanExecByCaseIds(caseIds, lastExecResult, executeUser, now);
    }


    /**
     * 关注/取消关注用例
     *
     * @param functionalCaseId functionalCaseId
     * @param userId           userId
     */
    public void editFollower(String functionalCaseId, String userId) {
        checkFunctionalCase(functionalCaseId);
        FunctionalCaseFollowerExample example = new FunctionalCaseFollowerExample();
        example.createCriteria().andCaseIdEqualTo(functionalCaseId).andUserIdEqualTo(userId);
        if (functionalCaseFollowerMapper.countByExample(example) > 0) {
            functionalCaseFollowerMapper.deleteByPrimaryKey(functionalCaseId, userId);
        } else {
            FunctionalCaseFollower functionalCaseFollower = new FunctionalCaseFollower();
            functionalCaseFollower.setCaseId(functionalCaseId);
            functionalCaseFollower.setUserId(userId);
            functionalCaseFollowerMapper.insert(functionalCaseFollower);
        }
    }


    /**
     * 删除用例
     *
     * @param request request
     * @param userId  userId
     */
    public void deleteFunctionalCase(FunctionalCaseDeleteRequest request, String userId) {
        handDeleteFunctionalCase(Collections.singletonList(request.getId()), request.getDeleteAll(), userId, request.getProjectId());
    }

    public void handDeleteFunctionalCase(List<String> ids, Boolean deleteAll, String userId, String projectId) {
        Map<String, Object> param = new HashMap<>();
        if (Boolean.TRUE.equals(deleteAll)) {
            //全部删除  进入回收站
            List<String> refId = extFunctionalCaseMapper.getRefIds(ids, false);
            FunctionalCaseExample functionalCaseExample = new FunctionalCaseExample();
            functionalCaseExample.createCriteria().andRefIdIn(refId).andProjectIdEqualTo(projectId).andDeletedEqualTo(false);
            List<FunctionalCase> functionalCases = functionalCaseMapper.selectByExample(functionalCaseExample);
            List<String> caseIds = functionalCases.stream().map(FunctionalCase::getId).toList();
            requireDeletionIdle(caseIds,projectId);
            param.put(CaseEvent.Param.CASE_IDS, CollectionUtils.isNotEmpty(caseIds) ? caseIds : new ArrayList<>());
            caseIds.forEach(id -> triggerHubCaseDelete(id, userId));
            doDelete(caseIds,userId);
        } else {
            requireDeletionIdle(ids,projectId);
            param.put(CaseEvent.Param.CASE_IDS, CollectionUtils.isNotEmpty(ids) ? ids : new ArrayList<>());
            ids.forEach(id -> triggerHubCaseDelete(id, userId));
            doDelete(ids, userId);
        }
        User user = userMapper.selectByPrimaryKey(userId);
        functionalCaseNoticeService.batchSendNotice(projectId, ids, user, NoticeConstants.Event.DELETE);
        param.put(CaseEvent.Param.USER_ID, userId);
        param.put(CaseEvent.Param.EVENT_NAME, CaseEvent.Event.DELETE_FUNCTIONAL_CASE);
        provider.updateCaseReview(param);
    }

    @Resource private org.springframework.jdbc.core.JdbcTemplate caseLifecycleJdbc;
    private void requireDeletionIdle(List<String> ids,String projectId) {
        if(ids==null||ids.isEmpty())throw new MSException("请选择要删除的用例");
        for(String id:ids.stream().distinct().sorted().toList()) {
            var rows=caseLifecycleJdbc.queryForList("SELECT id FROM functional_case WHERE id=? AND project_id=? AND deleted=0 FOR UPDATE",id,projectId);
            if(rows.size()!=1)throw new MSException("用例已变化，请刷新列表后重试");
        }
        String markers=String.join(",",Collections.nCopies(ids.size(),"?"));
        Long active=caseLifecycleJdbc.queryForObject("SELECT COUNT(*) FROM ai_execution_task t JOIN ai_execution_case c ON c.task_id=t.id WHERE c.case_id IN ("+markers+") AND t.status NOT IN ('SUCCESS','PARTIAL_SUCCESS','FAILED','CANCELED','EXPIRED')",Long.class,ids.toArray());
        if(active!=null&&active>0)throw new MSException("存在未结束的执行任务，请从用例列表重新预检并选择等待或停止后删除");
    }


    private void doDelete(List<String> ids, String userId) {
        var affectedPlans = planReviewPersistence.beforeCaseMutation(ids);
        ids.forEach(id -> {
            FunctionalCase functionalCase = new FunctionalCase();
            functionalCase.setDeleted(true);
            functionalCase.setId(id);
            functionalCase.setDeleteUser(userId);
            functionalCase.setDeleteTime(System.currentTimeMillis());
            functionalCase.setUpdateTime(System.currentTimeMillis());
            functionalCaseMapper.updateByPrimaryKeySelective(functionalCase);
        });
        planReviewPersistence.afterCaseMutation(affectedPlans);
    }

    @Resource
    private io.metersphere.functional.planreview.PlanReviewPersistence planReviewPersistence;


    /**
     * 根据用例id 获取用例是否存在多个版本
     *
     * @param functionalCaseId functionalCaseId
     * @return List<FunctionalCaseVersionDTO>
     */
    public List<FunctionalCaseVersionDTO> getFunctionalCaseVersion(String functionalCaseId) {
        FunctionalCase functionalCase = checkFunctionalCase(functionalCaseId);
        return extFunctionalCaseMapper.getFunctionalCaseByRefId(functionalCase.getRefId());
    }

    /**
     * 列表查询
     *
     * @param request request
     * @return List<FunctionalCasePageDTO>
     */
    public List<FunctionalCasePageDTO> getFunctionalCasePage(FunctionalCasePageRequest request, Boolean deleted, Boolean isRepeat) {
        List<FunctionalCasePageDTO> functionalCaseLists = extFunctionalCaseMapper.list(request, deleted, isRepeat);
        if (CollectionUtils.isEmpty(functionalCaseLists)) {
            return new ArrayList<>();
        }
        //处理自定义字段值
        String projectId = StringUtils.defaultIfBlank(request.getProjectId(), functionalCaseLists.get(0).getProjectId());
        List<FunctionalCasePageDTO> result = handleCustomFields(functionalCaseLists, projectId);
        enrichFunctionalCasePageOverview(result, projectId, SessionUtils.getUserId());
        return result;
    }

    public FunctionalCasePersonalProgressDTO getPersonalProgress(String projectId, String userId) {
        FunctionalCasePersonalProgressDTO progress = extFunctionalCaseMapper.getPersonalProgress(projectId, userId);
        if (progress == null) {
            progress = emptyPersonalProgress();
        }
        return progress;
    }

    public FunctionalCaseOverviewDTO getOverview(String caseId, String userId) {
        FunctionalCaseDetailDTO detail = getFunctionalCaseDetail(caseId, userId, false);
        FunctionalCaseOverviewDTO overviewDTO = new FunctionalCaseOverviewDTO();
        overviewDTO.setReviews(extFunctionalCaseMapper.getReviewOverview(caseId));
        overviewDTO.setTestPlans(extFunctionalCaseMapper.getTestPlanOverview(caseId));
        overviewDTO.setPersonalProgress(getPersonalProgress(detail.getProjectId(), userId));
        return overviewDTO;
    }

    private void enrichFunctionalCasePageOverview(List<FunctionalCasePageDTO> functionalCaseLists, String projectId, String userId) {
        if (CollectionUtils.isEmpty(functionalCaseLists)) {
            return;
        }
        List<String> ids = functionalCaseLists.stream().map(FunctionalCasePageDTO::getId).collect(Collectors.toList());
        List<FunctionalCaseTestPlanOverviewDTO> testPlanOverviews = extFunctionalCaseMapper.getTestPlanOverviewByCaseIds(ids);
        Map<String, List<FunctionalCaseTestPlanOverviewDTO>> testPlanMap = CollectionUtils.isEmpty(testPlanOverviews)
                ? new HashMap<>()
                : testPlanOverviews.stream().collect(Collectors.groupingBy(FunctionalCaseTestPlanOverviewDTO::getCaseId, LinkedHashMap::new, Collectors.toList()));
        FunctionalCasePersonalProgressDTO personalProgress = StringUtils.isBlank(projectId) || StringUtils.isBlank(userId)
                ? emptyPersonalProgress()
                : getPersonalProgress(projectId, userId);
        functionalCaseLists.forEach(functionalCasePageDTO -> {
            functionalCasePageDTO.setTestPlans(testPlanMap.getOrDefault(functionalCasePageDTO.getId(), new ArrayList<>()));
            functionalCasePageDTO.setPersonalProgress(personalProgress);
        });
    }

    private FunctionalCasePersonalProgressDTO emptyPersonalProgress() {
        FunctionalCasePersonalProgressDTO progress = new FunctionalCasePersonalProgressDTO();
        progress.setTotal(0L);
        progress.setExecuted(0L);
        progress.setPassed(0L);
        progress.setFailed(0L);
        progress.setBlocked(0L);
        progress.setSkipped(0L);
        progress.setUnexecuted(0L);
        return progress;
    }

    private List<FunctionalCasePageDTO> handleCustomFields(List<FunctionalCasePageDTO> functionalCaseLists, String projectId) {
        List<String> ids = functionalCaseLists.stream().map(FunctionalCasePageDTO::getId).collect(Collectors.toList());
        Map<String, List<FunctionalCaseCustomFieldDTO>> collect = getCaseCustomFiledMap(ids, projectId);
        Set<String> userIds = extractUserIds(functionalCaseLists);
        Map<String, String> userMap = userLoginService.getUserNameMap(new ArrayList<>(userIds));
        functionalCaseLists.forEach(functionalCasePageDTO -> {
            functionalCasePageDTO.setCustomFields(collect.get(functionalCasePageDTO.getId()));
            functionalCasePageDTO.setCreateUserName(userMap.get(functionalCasePageDTO.getCreateUser()));
            functionalCasePageDTO.setUpdateUserName(userMap.get(functionalCasePageDTO.getUpdateUser()));
            functionalCasePageDTO.setDeleteUserName(userMap.get(functionalCasePageDTO.getDeleteUser()));
            functionalCasePageDTO.setExecuteUserName(userMap.get(functionalCasePageDTO.getExecuteUser()));
            functionalCasePageDTO.setLastExecuteUserName(userMap.get(functionalCasePageDTO.getLastExecuteUser()));
        });
        return functionalCaseLists;

    }

    private Set<String> extractUserIds(List<FunctionalCasePageDTO> list) {
        return list.stream()
                .flatMap(functionalCasePageDTO -> Stream.of(functionalCasePageDTO.getUpdateUser(), functionalCasePageDTO.getDeleteUser(), functionalCasePageDTO.getCreateUser(), functionalCasePageDTO.getExecuteUser(), functionalCasePageDTO.getLastExecuteUser()))
                .filter(StringUtils::isNotBlank)
                .collect(Collectors.toSet());
    }

    public Map<String, List<FunctionalCaseCustomFieldDTO>> getCaseCustomFiledMap(List<String> ids, String projectId) {
        List<CustomFieldOption> memberCustomOption = StringUtils.isBlank(projectId)
                ? new ArrayList<>()
                : projectTemplateService.getMemberOptions(projectId);
        List<FunctionalCaseCustomFieldDTO> customFields = functionalCaseCustomFieldService.getCustomFieldsByCaseIds(ids);
        customFields.forEach(customField -> {
            if (customField.getInternal()) {
                customField.setFieldName(baseCustomFieldService.translateInternalField(customField.getFieldName()));
            }
        });
        List<String> fieldIds = customFields.stream().map(FunctionalCaseCustomFieldDTO::getFieldId).toList();
        List<CustomFieldOption> fieldOptions = baseCustomFieldOptionService.getByFieldIds(fieldIds);
        Map<String, List<CustomFieldOption>> customOptions = fieldOptions.stream().collect(Collectors.groupingBy(CustomFieldOption::getFieldId));
        customFields.forEach(customField -> {
            customField.setOptions(customOptions.get(customField.getFieldId()));
            if (StringUtils.equalsAnyIgnoreCase(customField.getType(), CustomFieldType.MEMBER.name(), CustomFieldType.MULTIPLE_MEMBER.name())) {
                customField.setOptions(memberCustomOption);
            }
        });
        return customFields.stream().collect(Collectors.groupingBy(FunctionalCaseCustomFieldDTO::getCaseId));
    }

    public void batchDeleteFunctionalCaseToGc(FunctionalCaseBatchRequest request, String userId) {
        List<String> ids = doSelectIds(request, request.getProjectId());
        if (CollectionUtils.isNotEmpty(ids)) {
            handDeleteFunctionalCase(ids, request.getDeleteAll(), userId, request.getProjectId());
        }
    }


    public <T> List<String> doSelectIds(T dto, String projectId) {
        BaseFunctionalCaseBatchDTO request = (BaseFunctionalCaseBatchDTO) dto;
        if (request.isSelectAll()) {
            List<String> ids = extFunctionalCaseMapper.getIds(request, projectId, false);
            if (CollectionUtils.isNotEmpty(request.getExcludeIds())) {
                ids.removeAll(request.getExcludeIds());
            }
            return ids;
        } else {
            return request.getSelectIds();
        }
    }


    /**
     * 批量移动用例
     *
     * @param request request
     * @param userId  userId
     */
    public void batchMoveFunctionalCase(FunctionalCaseBatchMoveRequest request, String userId) {
        List<String> ids = doSelectIds(request, request.getProjectId());
        batchMoveFunctionalCaseByIds(request, userId, ids);
    }

    public void batchMoveFunctionalCaseByIds(FunctionalCaseBatchMoveRequest request, String userId, List<String> ids) {
        if (CollectionUtils.isNotEmpty(ids)) {
            User user = userMapper.selectByPrimaryKey(userId);
            List<String> refId = extFunctionalCaseMapper.getRefIds(ids, false);
            extFunctionalCaseMapper.batchMoveModule(request, refId, userId);
            functionalCaseNoticeService.batchSendNotice(request.getProjectId(), ids, user, NoticeConstants.Event.UPDATE);
            // 移动后同步至默认项目对应项目文件夹
            ids.forEach(id -> triggerHubCaseSync(request.getProjectId(), id, userId));
        }
    }

    /**
     * 批量复制用例
     *
     * @param request request
     * @param userId  userId
     */
    public void batchCopyFunctionalCase(FunctionalCaseBatchMoveRequest request, String userId, String organizationId) {
        List<String> ids = doSelectIds(request, request.getProjectId());
        if (CollectionUtils.isNotEmpty(ids)) {
            //基本信息
            Map<String, FunctionalCase> functionalCaseMap = copyBaseInfo(request.getProjectId(), ids);
            //大字段
            Map<String, FunctionalCaseBlob> functionalCaseBlobMap = copyBlobInfo(ids);
            //附件 本地附件
            Map<String, List<FunctionalCaseAttachment>> attachmentMap = functionalCaseAttachmentService.getAttachmentByCaseIds(ids);
            //文件库附件
            Map<String, List<FileAssociation>> fileAssociationMap = functionalCaseAttachmentService.getFileAssociationByCaseIds(ids);
            //自定义字段
            Map<String, List<FunctionalCaseCustomField>> customFieldMap = functionalCaseCustomFieldService.getCustomFieldMapByCaseIds(ids);

            AtomicReference<Long> nextOrder = new AtomicReference<>(getNextOrder(request.getProjectId()));

            List<FunctionalCase> addList = new ArrayList<>();
            List<FunctionalCaseBlob> addBlobList = new ArrayList<>();
            List<FunctionalCaseAttachment> addAttachMentList = new ArrayList<>();
            List<FunctionalCaseCustomField> addCustomFieldList = new ArrayList<>();
            Map<String, List<String>> addFileAssociationMap = new HashMap<>();
            Map<FunctionalCase, FunctionalCaseHistoryLogDTO> addLogMap = new HashMap<>();

            for (String s : ids) {
                String id = IDGenerator.nextStr();
                FunctionalCase functionalCase = functionalCaseMap.get(s);
                FunctionalCaseBlob functionalCaseBlob = functionalCaseBlobMap.get(s);
                List<FunctionalCaseAttachment> caseAttachments = attachmentMap.get(s);
                List<FileAssociation> fileAssociationList = fileAssociationMap.get(s);
                List<FunctionalCaseCustomField> customFields = customFieldMap.get(s);
                Long num = functionalCase.getNum();

                Optional.ofNullable(functionalCase).ifPresent(functional -> {
                    functional.setId(id);
                    functional.setRefId(id);
                    functional.setModuleId(request.getModuleId());
                    functional.setNum(getNextNum(request.getProjectId()));
                    functional.setName(getCopyName(functionalCase.getName(), num, functional.getNum()));
                    functional.setReviewStatus(FunctionalCaseReviewStatus.UN_REVIEWED.name());
                    functional.setPos(nextOrder.get());
                    functional.setLastExecuteResult(ExecStatus.PENDING.name());
                    functional.setCreateUser(userId);
                    functional.setUpdateUser(userId);
                    functional.setCreateTime(System.currentTimeMillis());
                    functional.setUpdateTime(System.currentTimeMillis());
                    functional.setAiCreate(false);
                    addList.add(functional);

                    functionalCaseBlob.setId(id);
                    addBlobList.add(functionalCaseBlob);
                    nextOrder.updateAndGet(v -> v + ServiceUtils.POS_STEP);
                });

                if (CollectionUtils.isNotEmpty(caseAttachments)) {
                    caseAttachments.forEach(attachment -> {
                        attachment.setId(IDGenerator.nextStr());
                        attachment.setCaseId(id);
                        attachment.setCreateUser(userId);
                        attachment.setCreateTime(System.currentTimeMillis());
                        addAttachMentList.add(attachment);
                    });
                }

                if (CollectionUtils.isNotEmpty(customFields)) {
                    customFields.forEach(customField -> {
                        customField.setCaseId(id);
                        addCustomFieldList.add(customField);
                    });
                }

                if (CollectionUtils.isNotEmpty(fileAssociationList)) {
                    List<String> fileIds = fileAssociationList.stream().map(FileAssociation::getFileId).collect(Collectors.toList());
                    addFileAssociationMap.put(id, fileIds);
                }

                //日志
                FunctionalCaseHistoryLogDTO historyLogDTO = new FunctionalCaseHistoryLogDTO();
                historyLogDTO.setFunctionalCase(functionalCase);
                historyLogDTO.setFunctionalCaseBlob(functionalCaseBlob);
                historyLogDTO.setCustomFields(customFields);
                historyLogDTO.setCaseAttachments(caseAttachments);
                historyLogDTO.setFileAssociationList(fileAssociationList);
                addLogMap.put(functionalCase, historyLogDTO);
            }
            SubListUtils.dealForSubList(addList, 500, subList -> {
                functionalCaseMapper.batchInsert(subList);
            });
            SubListUtils.dealForSubList(addBlobList, 500, subList -> {
                functionalCaseBlobMapper.batchInsert(subList);
            });
            SubListUtils.dealForSubList(addAttachMentList, 500, subList -> {
                functionalCaseAttachmentService.batchSaveAttachment(subList);
            });
            SubListUtils.dealForSubList(addCustomFieldList, 500, subList -> {
                functionalCaseCustomFieldService.batchSaveCustomField(subList);
            });
            addFileAssociationMap.entrySet().forEach(entry -> {
                functionalCaseAttachmentService.association(entry.getValue(), entry.getKey(), userId, FUNCTIONAL_CASE_BATCH_COPY_FILE_LOG_URL, request.getProjectId());
            });
            addLogMap.entrySet().forEach(entry -> {
                saveAddDataLog(entry.getKey(), new FunctionalCaseHistoryLogDTO(), entry.getValue(), userId, organizationId, OperationLogType.ADD.name(), OperationLogModule.CASE_MANAGEMENT_CASE_CASE);
            });

            User user = userMapper.selectByPrimaryKey(userId);
            functionalCaseNoticeService.batchSendNotice(request.getProjectId(), ids, user, NoticeConstants.Event.CREATE);
            // 复制产生的新用例同步至默认项目
            addList.forEach(c -> triggerHubCaseSync(request.getProjectId(), c.getId(), userId));


        }
    }

    private String getCopyName(String name, long oldNum, long newNum) {
        if (!StringUtils.startsWith(name, "copy_")) {
            name = "copy_" + name;
        }
        if (name.length() > 250) {
            name = name.substring(0, 200) + "...";
        }
        if (StringUtils.endsWith(name, "_" + oldNum)) {
            name = StringUtils.substringBeforeLast(name, "_" + oldNum);
        }
        name = name + "_" + newNum;
        return name;
    }


    public Map<String, FunctionalCaseBlob> copyBlobInfo(List<String> ids) {
        FunctionalCaseBlobExample blobExample = new FunctionalCaseBlobExample();
        blobExample.createCriteria().andIdIn(ids);
        List<FunctionalCaseBlob> functionalCaseBlobs = functionalCaseBlobMapper.selectByExampleWithBLOBs(blobExample);
        return functionalCaseBlobs.stream().collect(Collectors.toMap(FunctionalCaseBlob::getId, functionalCaseBlob -> functionalCaseBlob));
    }

    public Map<String, FunctionalCase> copyBaseInfo(String projectId, List<String> ids) {
        FunctionalCaseExample example = new FunctionalCaseExample();
        example.createCriteria().andProjectIdEqualTo(projectId).andDeletedEqualTo(false).andIdIn(ids);
        List<FunctionalCase> functionalCaseLists = functionalCaseMapper.selectByExample(example);
        return functionalCaseLists.stream().collect(Collectors.toMap(FunctionalCase::getId, functionalCase -> functionalCase));
    }


    /**
     * 批量编辑
     *
     * @param request request
     * @param userId  userId
     */
    public void batchEditFunctionalCase(FunctionalCaseBatchEditRequest request, String userId) {
        List<String> ids = doSelectIds(request, request.getProjectId());
        if (CollectionUtils.isNotEmpty(ids)) {
            User user = userMapper.selectByPrimaryKey(userId);
            boolean hasTagEdit = CollectionUtils.isNotEmpty(request.getTags());
            boolean hasCustomFieldEdit = Optional.ofNullable(request.getCustomField()).map(CaseCustomFieldDTO::getFieldId).filter(StringUtils::isNotBlank).isPresent();
            //标签处理
            handleTags(request, userId, ids);
            //自定义字段处理
            handleCustomFields(request, userId, ids);
            //执行结果
            List<String> lastExecuteResultChangedIds = handleLastExecuteResult(request, userId, ids);
            //基本信息
            List<String> updateIds = ids;
            if (!hasTagEdit && !hasCustomFieldEdit && StringUtils.isNotBlank(request.getLastExecuteResult())) {
                updateIds = lastExecuteResultChangedIds;
            }
            if (CollectionUtils.isNotEmpty(updateIds)) {
                FunctionalCase functionalCase = new FunctionalCase();
                functionalCase.setProjectId(request.getProjectId());
                functionalCase.setUpdateTime(System.currentTimeMillis());
                functionalCase.setUpdateUser(userId);
                extFunctionalCaseMapper.batchUpdate(functionalCase, updateIds);
                functionalCaseNoticeService.batchSendNotice(request.getProjectId(), updateIds, user, NoticeConstants.Event.UPDATE);
                // 写入路径单次快照（无中间态；开关默认关）
                resourceEditService.recordWritePathSnapshots(
                        io.metersphere.sdk.constants.ResourceEditConstants.TYPE_FUNCTIONAL_CASE,
                        request.getProjectId(), updateIds, userId);
            }
        }

    }

    private List<String> handleLastExecuteResult(FunctionalCaseBatchEditRequest request, String userId, List<String> ids) {
        if (StringUtils.isBlank(request.getLastExecuteResult())) {
            return new ArrayList<>();
        }
        List<FunctionalCase> functionalCases = extFunctionalCaseMapper.getLogInfo(ids, false);
        List<String> changedIds = functionalCases.stream()
                .filter(functionalCase -> !StringUtils.equals(request.getLastExecuteResult(), functionalCase.getLastExecuteResult()))
                .map(FunctionalCase::getId)
                .toList();
        if (CollectionUtils.isEmpty(changedIds)) {
            return new ArrayList<>();
        }
        long now = System.currentTimeMillis();
        FunctionalCase functionalCase = new FunctionalCase();
        functionalCase.setLastExecuteResult(request.getLastExecuteResult());
        functionalCase.setLastExecuteUser(userId);
        functionalCase.setLastExecuteTime(now);
        functionalCase.setProjectId(request.getProjectId());
        functionalCase.setUpdateTime(now);
        functionalCase.setUpdateUser(userId);
        extFunctionalCaseMapper.batchUpdate(functionalCase, changedIds);
        syncAssociatedPlanCaseExec(changedIds, request.getLastExecuteResult(), userId, now);
        return changedIds;
    }

    /**
     * 批量更新执行人
     *
     * @param request request
     */
    public void batchUpdateExecutor(FunctionalCaseBatchUpdateExecutorRequest request) {
        List<String> ids = doSelectIds(request, request.getProjectId());
        if (CollectionUtils.isNotEmpty(ids)) {
            String executorId = StringUtils.trimToNull(request.getUserId());
            extFunctionalCaseMapper.batchUpdateExecutor(ids, executorId);
            extFunctionalCaseMapper.syncPlanExecutorByCaseIds(ids, executorId);
        }
    }

    private void handleCustomFields(FunctionalCaseBatchEditRequest request, String userId, List<String> ids) {
        boolean customField = Optional.ofNullable(request.getCustomField()).map(o -> o.getFieldId()).isPresent();
        if (customField) {
            functionalCaseCustomFieldService.batchUpdate(request.getCustomField(), ids);
        }
    }

    private void handleTags(FunctionalCaseBatchEditRequest request, String userId, List<String> ids) {
        if (CollectionUtils.isNotEmpty(request.getTags())) {
            if (request.isAppend()) {
                //追加标签
                List<FunctionalCase> caseList = extFunctionalCaseMapper.getTagsByIds(ids);
                Map<String, FunctionalCase> collect = caseList.stream().collect(Collectors.toMap(FunctionalCase::getId, v -> v));

                SqlSession sqlSession = sqlSessionFactory.openSession(ExecutorType.BATCH);
                FunctionalCaseMapper caseMapper = sqlSession.getMapper(FunctionalCaseMapper.class);
                ids.forEach(id -> {
                    FunctionalCase functionalCase = new FunctionalCase();
                    if (CollectionUtils.isNotEmpty(collect.get(id).getTags())) {
                        List<String> tags = collect.get(id).getTags();
                        tags.addAll(request.getTags());
                        functionalCase.setTags(ServiceUtils.parseTags(tags));
                    } else {
                        functionalCase.setTags(ServiceUtils.parseTags(request.getTags()));
                    }
                    functionalCase.setId(id);
                    functionalCase.setUpdateTime(System.currentTimeMillis());
                    functionalCase.setUpdateUser(userId);
                    caseMapper.updateByPrimaryKeySelective(functionalCase);
                });
                sqlSession.flushStatements();
                SqlSessionUtils.closeSqlSession(sqlSession, sqlSessionFactory);
            } else {
                //替换标签
                FunctionalCase functionalCase = new FunctionalCase();
                functionalCase.setTags(request.isClear() ? new ArrayList<>() : ServiceUtils.parseTags(request.getTags()));
                functionalCase.setProjectId(request.getProjectId());
                functionalCase.setUpdateTime(System.currentTimeMillis());
                functionalCase.setUpdateUser(userId);
                extFunctionalCaseMapper.batchUpdate(functionalCase, ids);
            }
        } else if (request.isClear()){
            FunctionalCase functionalCase = new FunctionalCase();
            functionalCase.setTags(new ArrayList<>());
            functionalCase.setProjectId(request.getProjectId());
            functionalCase.setUpdateTime(System.currentTimeMillis());
            functionalCase.setUpdateUser(userId);
            extFunctionalCaseMapper.batchUpdate(functionalCase, ids);
        }


    }

    public Map<String, Long> moduleCount(FunctionalCasePageRequest request, boolean delete) {
        if (StringUtils.isNotEmpty(request.getTestPlanId())) {
            this.checkTestPlanRepeatCase(request);
        }
        //查出每个模块节点下的资源数量。 不需要按照模块进行筛选
        request.setModuleIds(null);
        List<ModuleCountDTO> moduleCountDTOList = extFunctionalCaseMapper.countModuleIdByRequest(request, delete);
        Map<String, Long> moduleCountMap = functionalCaseModuleService.getModuleCountMap(request.getProjectId(), moduleCountDTOList);
        //查出全部用例数量
        AtomicLong allCount = new AtomicLong(0);
        moduleCountDTOList.forEach(item -> allCount.addAndGet(item.getDataCount()));
        moduleCountMap.put(CASE_MODULE_COUNT_ALL, allCount.get());
        return moduleCountMap;

    }

    private void checkTestPlanRepeatCase(FunctionalCasePageRequest request) {
        TestPlanConfig testPlanConfig = testPlanConfigMapper.selectByPrimaryKey(request.getTestPlanId());
        if (testPlanConfig != null && BooleanUtils.isTrue(testPlanConfig.getRepeatCase())) {
            //测试计划允许重复用例，意思就是统计不受测试计划影响。去掉这个条件，
            request.setTestPlanId(null);
        }
    }

    public void editPos(PosRequest request) {
        ServiceUtils.updatePosField(request,
                FunctionalCase.class,
                functionalCaseMapper::selectByPrimaryKey,
                extFunctionalCaseMapper::getPrePos,
                extFunctionalCaseMapper::getLastPos,
                functionalCaseMapper::updateByPrimaryKeySelective);
    }

    public String checkNumExist(String num, String projectId) {
        FunctionalCaseExample example = new FunctionalCaseExample();
        example.createCriteria().andNumEqualTo(Long.valueOf(num)).andProjectIdEqualTo(projectId).andDeletedEqualTo(false);
        List<FunctionalCase> functionalCases = functionalCaseMapper.selectByExample(example);
        if (CollectionUtils.isNotEmpty(functionalCases)) {
            return functionalCases.getFirst().getId();
        }
        return null;
    }


    /**
     * 导入新建数据
     *
     * @param list            导入数据集合
     * @param request         request
     * @param moduleTree      模块树
     * @param customFieldsMap 当前默认模板的自定义字段
     * @param pathMap         模块路径
     * @param user            user
     */
    public void saveImportData(List<FunctionalCaseExcelData> list, FunctionalCaseImportRequest request, List<BaseTreeNode> moduleTree, Map<String, TemplateCustomFieldDTO> customFieldsMap, Map<String, String> pathMap, SessionUser user, AtomicLong lastPos) {
        for (var item : list) validateWriteSteps(item.getCaseEditType(), item.getSteps());
        //默认模板
        TemplateDTO defaultTemplateDTO = projectTemplateService.getDefaultTemplateDTO(request.getProjectId(), TemplateScene.FUNCTIONAL.name());
        //模块路径
        List<String> modulePath = list.stream().map(FunctionalCaseExcelData::getModule).toList();
        //构建模块树（若指定了左树选中文件夹，则在其下创建 Excel 模块路径）
        Map<String, String> caseModulePathMap = functionalCaseModuleService.createCaseModule(
                modulePath, request.getProjectId(), moduleTree, user.getId(), pathMap, resolveImportBaseModuleId(request));

        // Use the enclosing transaction, including asynchronous import item bookkeeping.
        FunctionalCaseMapper caseMapper = functionalCaseMapper;
        FunctionalCaseBlobMapper caseBlobMapper = functionalCaseBlobMapper;
        FunctionalCaseCustomFieldMapper customFieldMapper = functionalCaseCustomFieldMapper;
        List<FunctionalCaseDTO> noticeList = new ArrayList<>();
        List<FunctionalCaseHistoryLogDTO> historyLogDTOS = new ArrayList<>();
        List<LogDTO> logDTOS = new ArrayList<>();
        List<String> caseIds = new ArrayList<>();
        Long pos = lastPos.get();
        for (int i = 0; i < list.size(); i++) {
            parseInsertDataToModule(list.get(i), request, user.getId(), caseModulePathMap, defaultTemplateDTO, pos, caseMapper, caseBlobMapper, customFieldMapper, customFieldsMap, caseIds, historyLogDTOS);
            pos -= ServiceUtils.POS_STEP;
            //通知
            noticeModule(noticeList, list.get(i), request, user.getId(), customFieldsMap);
        }
        lastPos.set(pos);



        //新增用例记录日志
        historyLogDTOS.forEach(historyLogDTO -> {
            batchSaveImportData(historyLogDTO, new FunctionalCaseHistoryLogDTO(), user, OperationLogType.IMPORT.name(), OperationLogModule.CASE_MANAGEMENT_CASE_CASE, logDTOS);
        });
        operationLogService.batchAdd(logDTOS);

        List<Map> resources = new ArrayList<>();
        resources.addAll(JSON.parseArray(JSON.toJSONString(noticeList), Map.class));
        importEffectOutbox.enqueue(request.getProjectId(), user.getId(), caseIds, resources, NoticeConstants.Event.CREATE);
    }

    /** 导入目标文件夹：all/root/回收站视为未选中 */
    private String resolveImportBaseModuleId(FunctionalCaseImportRequest request) {
        String moduleId = request.getModuleId();
        if (StringUtils.isBlank(moduleId)
                || StringUtils.equalsAny(moduleId, "all", "recycle", ModuleConstants.DEFAULT_NODE_ID)) {
            return null;
        }
        return moduleId;
    }

    /**
     * 导入数据日志 批量
     *
     * @param historyLogDTO
     * @param functionalCaseHistoryLogDTO
     * @param user
     * @param type
     * @param module
     * @param logDTOS
     */
    private void batchSaveImportData(FunctionalCaseHistoryLogDTO historyLogDTO, FunctionalCaseHistoryLogDTO functionalCaseHistoryLogDTO, SessionUser user, String type, String module, List<LogDTO> logDTOS) {
        LogDTO dto = new LogDTO(
                historyLogDTO.getFunctionalCase().getProjectId(),
                user.getLastOrganizationId(),
                historyLogDTO.getFunctionalCase().getId(),
                user.getId(),
                type,
                module,
                historyLogDTO.getFunctionalCase().getName());
        dto.setHistory(true);
        dto.setPath("/functional/case/import/excel");
        dto.setMethod(HttpMethodConstants.POST.name());
        dto.setModifiedValue(JSON.toJSONBytes(historyLogDTO));
        dto.setOriginalValue(JSON.toJSONBytes(functionalCaseHistoryLogDTO));
        logDTOS.add(dto);
    }

    /**
     * 组装通知数据
     *
     * @param noticeList              xiao
     * @param functionalCaseExcelData
     * @param request
     * @param userId
     */
    private void noticeModule(List<FunctionalCaseDTO> noticeList, FunctionalCaseExcelData functionalCaseExcelData, FunctionalCaseImportRequest request, String userId, Map<String, TemplateCustomFieldDTO> customFieldsMap) {
        FunctionalCaseDTO functionalCaseDTO = new FunctionalCaseDTO();
        functionalCaseDTO.setTriggerMode(Translator.get("log.test_plan.functional_case"));
        functionalCaseDTO.setName(functionalCaseExcelData.getName().toString());
        functionalCaseDTO.setProjectId(request.getProjectId());
        functionalCaseDTO.setCaseEditType(functionalCaseExcelData.getCaseEditType());
        functionalCaseDTO.setCreateUser(userId);
        List<OptionDTO> fields = new ArrayList<>();
        Map<String, Object> customData = functionalCaseExcelData.getCustomData();
        customData.forEach((k, v) -> {
            if (customFieldsMap.containsKey(k)) {
                TemplateCustomFieldDTO templateCustomFieldDTO = customFieldsMap.get(k);
                OptionDTO optionDTO = new OptionDTO();
                optionDTO.setId(templateCustomFieldDTO.getFieldId());
                optionDTO.setName(templateCustomFieldDTO.getFieldName());
                fields.add(optionDTO);
            }
        });
        functionalCaseDTO.setFields(fields);
        noticeList.add(functionalCaseDTO);
    }

    private void parseInsertDataToModule(FunctionalCaseExcelData functionalCaseExcelData, FunctionalCaseImportRequest request, String userId, Map<String, String> caseModulePathMap, TemplateDTO defaultTemplateDTO, Long nextOrder,
                                         FunctionalCaseMapper caseMapper, FunctionalCaseBlobMapper caseBlobMapper, FunctionalCaseCustomFieldMapper customFieldMapper, Map<String, TemplateCustomFieldDTO> customFieldsMap, List<String> caseIds, List<FunctionalCaseHistoryLogDTO> historyLogDTOS) {
        //构建用例
        FunctionalCase functionalCase = new FunctionalCase();
        String caseId = IDGenerator.nextStr();
        functionalCase.setId(caseId);
        functionalCase.setNum(getNextNum(request.getProjectId()));
        String resolvedModuleId = caseModulePathMap.get(functionalCaseExcelData.getModule());
        if (StringUtils.isBlank(resolvedModuleId)) {
            resolvedModuleId = resolveImportBaseModuleId(request);
        }
        functionalCase.setModuleId(resolvedModuleId);
        functionalCase.setProjectId(request.getProjectId());
        Project importProject = projectMapper.selectByPrimaryKey(request.getProjectId());
        if (importProject == null) throw new MSException("导入项目不存在");
        functionalCase.setWorkspaceId(importProject.getOrganizationId());
        functionalCase.setTemplateId(defaultTemplateDTO.getId());
        functionalCase.setName(functionalCaseExcelData.getName().toString());
        functionalCase.setReviewStatus(FunctionalCaseReviewStatus.UN_REVIEWED.name());
        functionalCase.setTags(handleImportTags(functionalCaseExcelData.getTags()));
        functionalCase.setCaseEditType(StringUtils.defaultIfBlank(functionalCaseExcelData.getCaseEditType(), FunctionalCaseTypeConstants.CaseEditType.TEXT.name()));
        functionalCase.setPos(nextOrder);
        functionalCase.setVersionId(request.getVersionId());
        functionalCase.setRefId(caseId);
        functionalCase.setLastExecuteResult(ExecStatus.PENDING.name());
        functionalCase.setLatest(true);
        functionalCase.setCreateUser(userId);
        functionalCase.setUpdateUser(userId);
        functionalCase.setCreateTime(System.currentTimeMillis());
        functionalCase.setUpdateTime(System.currentTimeMillis());
        // 执行人：邮箱 → 用户名(id) → 姓名；解析失败时在校验阶段已拦截，此处仅写入成功解析结果
        if (StringUtils.isNotBlank(functionalCaseExcelData.getExecuteUserId())) {
            functionalCase.setExecuteUser(functionalCaseExcelData.getExecuteUserId());
        }
        caseMapper.insertSelective(functionalCase);
        functionalCaseExcelData.setImportedCaseId(caseId);

        //用例附属表
        FunctionalCaseBlob caseBlob = new FunctionalCaseBlob();
        caseBlob.setId(caseId);
        caseBlob.setSteps(StringUtils.defaultIfBlank(functionalCaseExcelData.getSteps(), StringUtils.EMPTY).getBytes(StandardCharsets.UTF_8));
        caseBlob.setTextDescription(StringUtils.defaultIfBlank(functionalCaseExcelData.getTextDescription(), StringUtils.EMPTY).getBytes(StandardCharsets.UTF_8));
        caseBlob.setExpectedResult(StringUtils.defaultIfBlank(functionalCaseExcelData.getExpectedResult(), StringUtils.EMPTY).getBytes(StandardCharsets.UTF_8));
        caseBlob.setPrerequisite(StringUtils.defaultIfBlank(functionalCaseExcelData.getPrerequisite(), StringUtils.EMPTY).getBytes(StandardCharsets.UTF_8));
        caseBlob.setDescription(StringUtils.defaultIfBlank(functionalCaseExcelData.getDescription(), StringUtils.EMPTY).getBytes(StandardCharsets.UTF_8));
        caseBlobMapper.insertSelective(caseBlob);

        //自定义字段
        List<FunctionalCaseCustomField> customFields = handleImportCustomField(functionalCaseExcelData, caseId, customFieldMapper, customFieldsMap, userId);

        caseIds.add(functionalCase.getId());
        historyLogDTOS.add(new FunctionalCaseHistoryLogDTO(functionalCase, caseBlob, customFields, new ArrayList<>(), new ArrayList<>()));

    }


    /**
     * 处理导入标签
     *
     * @param tags 标签
     * @return
     */
    public List<String> handleImportTags(String tags) {
        List<String> split = List.of(tags.split("[,;]"));
        return split.stream().map(String::trim).filter(StringUtils::isNotEmpty).collect(Collectors.toList());
    }

    /**
     * Excel 执行人解析：邮箱 → 用户名(id) → 姓名。
     * 姓名匹配到多个用户时返回 null（导入行记失败）。
     */
    public String resolveImportExecuteUser(String raw) {
        if (StringUtils.isBlank(raw)) {
            return null;
        }
        String keyword = StringUtils.trim(raw);
        // 1) 邮箱
        UserExample emailExample = new UserExample();
        emailExample.createCriteria().andEmailEqualTo(keyword);
        List<User> byEmail = userMapper.selectByExample(emailExample);
        if (CollectionUtils.isNotEmpty(byEmail)) {
            return byEmail.getFirst().getId();
        }
        // 2) 用户名（登录 ID）
        User byId = userMapper.selectByPrimaryKey(keyword);
        if (byId != null) {
            return byId.getId();
        }
        // 3) 姓名（唯一才采纳）
        UserExample nameExample = new UserExample();
        nameExample.createCriteria().andNameEqualTo(keyword);
        List<User> byName = userMapper.selectByExample(nameExample);
        if (CollectionUtils.size(byName) == 1) {
            return byName.getFirst().getId();
        }
        return null;
    }


    /**
     * 处理导入自定义字段
     *
     * @param functionalCaseExcelData 导入数据
     * @param caseId                  用例id
     * @param customFieldMapper       自定义字段mapper
     * @param customFieldsMap         当前默认模板的自定义字段
     */
    private List<FunctionalCaseCustomField> handleImportCustomField(FunctionalCaseExcelData functionalCaseExcelData, String caseId, FunctionalCaseCustomFieldMapper customFieldMapper, Map<String, TemplateCustomFieldDTO> customFieldsMap, String userId) {
        List<FunctionalCaseCustomField> customFields = new ArrayList<>();
        //需要保存的自定义字段
        Map<String, Object> customData = functionalCaseExcelData.getCustomData();
        customFieldsMap.forEach((k, v) -> {
            //用例等级如果没有默认值，则为P0
            if (StringUtils.equalsIgnoreCase(v.getInternalFieldKey(), "functional_priority") && (v.getDefaultValue() == null || StringUtils.isBlank(v.getDefaultValue().toString()))) {
                v.setDefaultValue("P0");
            }
            Object value = customData.get(k);
            FunctionalCaseCustomField caseCustomField = new FunctionalCaseCustomField();
            caseCustomField.setCaseId(caseId);
            caseCustomField.setFieldId(v.getFieldId());
            Optional.ofNullable(value).ifPresentOrElse(v1 -> {
                if ((v1.toString().length() == 2 && StringUtils.equals(v1.toString(), "[]")) || !StringUtils.isNotBlank(v1.toString())) {
                    setCustomFieldValue(v.getDefaultValue(), caseCustomField);
                } else {
                    setCustomFieldValue(v1, caseCustomField);
                }
            }, () -> {
                setCustomFieldValue(v.getDefaultValue(), caseCustomField);
            });

            if (StringUtils.equalsIgnoreCase(v.getType(), CustomFieldType.MEMBER.name()) && caseCustomField.getValue().contains("CREATE_USER")) {
                caseCustomField.setValue(userId);
            }
            if (StringUtils.equalsIgnoreCase(v.getType(), CustomFieldType.MULTIPLE_MEMBER.name()) && caseCustomField.getValue().contains("CREATE_USER")) {
                caseCustomField.setValue(caseCustomField.getValue().replace("CREATE_USER", userId));
            }
            customFields.add(caseCustomField);
            customFieldMapper.insertSelective(caseCustomField);
        });
        return customFields;
    }

    private void setCustomFieldValue(Object value, FunctionalCaseCustomField caseCustomField) {
        if (value != null && (StringUtils.equalsIgnoreCase(value.toString(), "[]") || value instanceof List)) {
            //数组类型
            caseCustomField.setValue(JSON.toJSONString(value));
        } else {
            caseCustomField.setValue(value == null ? StringUtils.EMPTY : value.toString());
        }
    }


    /**
     * 导入更新数据
     *
     * @param updateList      更新数据集合
     * @param request         request
     * @param moduleTree      模块树
     * @param customFieldsMap 当前默认模板的自定义字段
     * @param pathMap         路径map
     * @param user            用户
     */
    public void updateImportData(List<FunctionalCaseExcelData> updateList, FunctionalCaseImportRequest request, List<BaseTreeNode> moduleTree, Map<String, TemplateCustomFieldDTO> customFieldsMap, Map<String, String> pathMap, SessionUser user) {
        for (var item : updateList) validateWriteSteps(item.getCaseEditType(), item.getSteps());
        //默认模板
        TemplateDTO defaultTemplateDTO = projectTemplateService.getDefaultTemplateDTO(request.getProjectId(), TemplateScene.FUNCTIONAL.name());
        //模块路径
        List<String> modulePath = updateList.stream().map(FunctionalCaseExcelData::getModule).toList();
        //构建模块树
        Map<String, String> caseModulePathMap = functionalCaseModuleService.createCaseModule(
                modulePath, request.getProjectId(), moduleTree, user.getId(), pathMap, resolveImportBaseModuleId(request));

        //获取重新提审标识
        ProjectApplicationExample example = new ProjectApplicationExample();
        example.createCriteria().andProjectIdEqualTo(request.getProjectId()).andTypeEqualTo(ProjectApplicationType.CASE.CASE_RE_REVIEW.name());
        List<ProjectApplication> projectApplications = projectApplicationMapper.selectByExample(example);

        List<String> ids = updateList.stream().map(FunctionalCaseExcelData::getNum).toList();
        List<FunctionalCase> caseList = getCaseDataByIds(ids);
        Map<String, List<FunctionalCase>> collect = caseList.stream().collect(Collectors.groupingBy(FunctionalCase::getId));
        List<FunctionalCaseBlob> blobs = getBlobDataByIds(ids);
        Map<String, List<FunctionalCaseBlob>> blobsCollect = blobs.stream().collect(Collectors.groupingBy(FunctionalCaseBlob::getId));
        Map<String, List<FunctionalCaseCustomField>> customFieldMap = functionalCaseCustomFieldService.getCustomFieldMapByCaseIds(ids);

        // Use the enclosing transaction, including asynchronous import item bookkeeping.
        FunctionalCaseMapper caseMapper = functionalCaseMapper;
        FunctionalCaseBlobMapper caseBlobMapper = functionalCaseBlobMapper;
        FunctionalCaseCustomFieldMapper customFieldMapper = functionalCaseCustomFieldMapper;
        List<FunctionalCaseDTO> noticeList = new ArrayList<>();
        List<String> caseIds = new ArrayList<>();
        List<FunctionalCaseHistoryLogDTO> historyLogDTOS = new ArrayList<>();
        List<LogDTO> logDTOS = new ArrayList<>();

        for (int i = 0; i < updateList.size(); i++) {
            parseUpdateDataToModule(updateList.get(i), request, user.getId(), caseModulePathMap, defaultTemplateDTO, caseMapper, caseBlobMapper, customFieldMapper, customFieldsMap, collect, historyLogDTOS);
            // 重新提审的数据
            addStatusIds(projectApplications, caseIds, collect, blobsCollect, updateList.get(i));
            //通知
            noticeModule(noticeList, updateList.get(i), request, user.getId(), customFieldsMap);
        }



        //更新用例评审状态
        if (CollectionUtils.isNotEmpty(caseIds)) {
            caseReviewFunctionalCaseService.batchHandleStatusAndHistory(caseIds, user.getId());
        }

        // 日志
        historyLogDTOS.forEach(historyLogDTO -> {
            batchHandImportUpdateLog(historyLogDTO, collect, blobsCollect, customFieldMap, logDTOS, user);
        });
        operationLogService.batchAdd(logDTOS);

        List<Map> resources = new ArrayList<>();
        resources.addAll(JSON.parseArray(JSON.toJSONString(noticeList), Map.class));
        importEffectOutbox.enqueue(request.getProjectId(), user.getId(), new ArrayList<>(collect.keySet()), resources, NoticeConstants.Event.UPDATE);
    }

    private void batchHandImportUpdateLog(FunctionalCaseHistoryLogDTO newData, Map<String, List<FunctionalCase>> collect, Map<String, List<FunctionalCaseBlob>> blobsCollect, Map<String, List<FunctionalCaseCustomField>> customFieldMap, List<LogDTO> logDTOS, SessionUser user) {
        FunctionalCase oldCase = collect.get(newData.getFunctionalCase().getId()).getFirst();
        FunctionalCaseBlob oldBlod = blobsCollect.get(newData.getFunctionalCase().getId()).getFirst();
        List<FunctionalCaseCustomField> oldCustomFields = customFieldMap.get(newData.getFunctionalCase().getId());
        batchSaveImportData(newData, new FunctionalCaseHistoryLogDTO(oldCase, oldBlod, oldCustomFields, new ArrayList<>(), new ArrayList<>()), user, OperationLogType.IMPORT.name(), OperationLogModule.CASE_MANAGEMENT_CASE_CASE, logDTOS);
    }

    /**
     * 获取更新的用例大字段数据
     *
     * @param ids
     * @return
     */
    private List<FunctionalCaseBlob> getBlobDataByIds(List<String> ids) {
        FunctionalCaseBlobExample blobExample = new FunctionalCaseBlobExample();
        blobExample.createCriteria().andIdIn(ids);
        return functionalCaseBlobMapper.selectByExampleWithBLOBs(blobExample);
    }

    /**
     * 获取更新的用例数据
     *
     * @param ids
     * @return
     */
    public List<FunctionalCase> getCaseDataByIds(List<String> ids) {
        FunctionalCaseExample example = new FunctionalCaseExample();
        example.createCriteria().andIdIn(ids);
        return functionalCaseMapper.selectByExample(example);
    }


    private void parseUpdateDataToModule(FunctionalCaseExcelData functionalCaseExcelData, FunctionalCaseImportRequest request, String userId, Map<String, String> caseModulePathMap, TemplateDTO defaultTemplateDTO, FunctionalCaseMapper caseMapper, FunctionalCaseBlobMapper caseBlobMapper,
                                         FunctionalCaseCustomFieldMapper customFieldMapper, Map<String, TemplateCustomFieldDTO> customFieldsMap, Map<String, List<FunctionalCase>> collect, List<FunctionalCaseHistoryLogDTO> historyLogDTOS) {
        //用例表
        FunctionalCase functionalCase = collect.get(functionalCaseExcelData.getNum()).getFirst();

        functionalCase.setName(functionalCaseExcelData.getName().toString());
        functionalCase.setModuleId(caseModulePathMap.get(functionalCaseExcelData.getModule()));
        if (StringUtils.isBlank(functionalCase.getModuleId())) {
            functionalCase.setModuleId(resolveImportBaseModuleId(request));
        }
        functionalCase.setTags(handleImportTags(functionalCaseExcelData.getTags()));
        functionalCase.setCaseEditType(StringUtils.defaultIfBlank(functionalCaseExcelData.getCaseEditType(), FunctionalCaseTypeConstants.CaseEditType.TEXT.name()));
        //模板
        functionalCase.setTemplateId(defaultTemplateDTO.getId());
        functionalCase.setVersionId(request.getVersionId());
        functionalCase.setUpdateUser(userId);
        functionalCase.setUpdateTime(System.currentTimeMillis());
        if (StringUtils.isNotBlank(functionalCaseExcelData.getExecuteUserId())) {
            functionalCase.setExecuteUser(functionalCaseExcelData.getExecuteUserId());
        }
        caseMapper.updateByPrimaryKeySelective(functionalCase);

        //用例附属表
        FunctionalCaseBlob caseBlob = new FunctionalCaseBlob();
        caseBlob.setId(functionalCase.getId());
        caseBlob.setSteps(StringUtils.defaultIfBlank(functionalCaseExcelData.getSteps(), StringUtils.EMPTY).getBytes(StandardCharsets.UTF_8));
        caseBlob.setTextDescription(StringUtils.defaultIfBlank(functionalCaseExcelData.getTextDescription(), StringUtils.EMPTY).getBytes(StandardCharsets.UTF_8));
        caseBlob.setExpectedResult(StringUtils.defaultIfBlank(functionalCaseExcelData.getExpectedResult(), StringUtils.EMPTY).getBytes(StandardCharsets.UTF_8));
        caseBlob.setPrerequisite(StringUtils.defaultIfBlank(functionalCaseExcelData.getPrerequisite(), StringUtils.EMPTY).getBytes(StandardCharsets.UTF_8));
        caseBlob.setDescription(StringUtils.defaultIfBlank(functionalCaseExcelData.getDescription(), StringUtils.EMPTY).getBytes(StandardCharsets.UTF_8));
        caseBlobMapper.updateByPrimaryKeyWithBLOBs(caseBlob);

        //自定义字段
        List<FunctionalCaseCustomField> customFields = handleUpdateCustomField(functionalCaseExcelData, functionalCase.getId(), customFieldMapper, customFieldsMap, userId);

        // 记录新值
        historyLogDTOS.add(new FunctionalCaseHistoryLogDTO(functionalCase, caseBlob, customFields, new ArrayList<>(), new ArrayList<>()));

    }

    private void addStatusIds(List<ProjectApplication> projectApplications, List<String> caseIds, Map<String, List<FunctionalCase>> collect, Map<String, List<FunctionalCaseBlob>> blobsCollect, FunctionalCaseExcelData functionalCaseExcelData) {
        FunctionalCase functionalCase = collect.get(functionalCaseExcelData.getNum()).getFirst();
        if (CollectionUtils.isNotEmpty(projectApplications) && Boolean.valueOf(projectApplications.getFirst().getTypeValue())) {
            FunctionalCaseBlob blob = blobsCollect.get(functionalCaseExcelData.getNum()).getFirst();
            if (!StringUtils.equals(functionalCase.getName(), functionalCaseExcelData.getName().toString())
                    || !StringUtils.equals(new String(blob.getSteps(), StandardCharsets.UTF_8), StringUtils.defaultIfBlank(functionalCaseExcelData.getSteps(), StringUtils.EMPTY))
                    || !StringUtils.equals(new String(blob.getTextDescription(), StandardCharsets.UTF_8), StringUtils.defaultIfBlank(functionalCaseExcelData.getTextDescription(), StringUtils.EMPTY))
                    || !StringUtils.equals(new String(blob.getExpectedResult(), StandardCharsets.UTF_8), StringUtils.defaultIfBlank(functionalCaseExcelData.getExpectedResult(), StringUtils.EMPTY))) {
                caseIds.add(functionalCase.getId());
            }
        }
    }

    private List<FunctionalCaseCustomField> handleUpdateCustomField(FunctionalCaseExcelData functionalCaseExcelData, String caseId, FunctionalCaseCustomFieldMapper customFieldMapper, Map<String, TemplateCustomFieldDTO> customFieldsMap, String userId) {
        FunctionalCaseCustomFieldExample fieldExample = new FunctionalCaseCustomFieldExample();
        fieldExample.createCriteria().andCaseIdEqualTo(caseId);
        customFieldMapper.deleteByExample(fieldExample);
        List<FunctionalCaseCustomField> customFields = handleImportCustomField(functionalCaseExcelData, caseId, customFieldMapper, customFieldsMap, userId);
        return customFields;
    }


    /**
     * 保存日志
     *
     * @param functionalCase 用例
     * @param originalValue  原值
     * @param modifiedLogDTO 新值
     */
    private void saveAddDataLog(FunctionalCase functionalCase, FunctionalCaseHistoryLogDTO originalValue, FunctionalCaseHistoryLogDTO modifiedLogDTO, String userId, String organizationId, String type, String module) {
        LogDTO dto = new LogDTO(
                functionalCase.getProjectId(),
                organizationId,
                functionalCase.getId(),
                userId,
                type,
                module,
                functionalCase.getName());
        dto.setHistory(true);
        dto.setPath("/functional/case/add");
        dto.setMethod(HttpMethodConstants.POST.name());
        dto.setModifiedValue(JSON.toJSONBytes(modifiedLogDTO));
        dto.setOriginalValue(JSON.toJSONBytes(originalValue));
        operationLogService.add(dto);
    }

    /**
     * 日志原值
     *
     * @param functionalCase
     * @return
     */
    private FunctionalCaseHistoryLogDTO getAddLogModule(FunctionalCase functionalCase) {
        FunctionalCaseBlob functionalCaseBlob = functionalCaseBlobMapper.selectByPrimaryKey(functionalCase.getId());
        //自定义字段
        FunctionalCaseCustomFieldExample fieldExample = new FunctionalCaseCustomFieldExample();
        fieldExample.createCriteria().andCaseIdEqualTo(functionalCase.getId());
        List<FunctionalCaseCustomField> customFields = functionalCaseCustomFieldMapper.selectByExample(fieldExample);

        //附件  本地 + 文件库
        FunctionalCaseAttachmentExample attachmentExample = new FunctionalCaseAttachmentExample();
        attachmentExample.createCriteria().andCaseIdEqualTo(functionalCase.getId());
        List<FunctionalCaseAttachment> caseAttachments = functionalCaseAttachmentMapper.selectByExample(attachmentExample);

        FileAssociationExample example = new FileAssociationExample();
        example.createCriteria().andSourceIdEqualTo(functionalCase.getId());
        List<FileAssociation> fileAssociationList = fileAssociationMapper.selectByExample(example);


        FunctionalCaseHistoryLogDTO historyLogDTO = new FunctionalCaseHistoryLogDTO(functionalCase, functionalCaseBlob, customFields, caseAttachments, fileAssociationList);
        return historyLogDTO;
    }

    public List<OperationHistoryDTO> operationHistoryList(OperationHistoryRequest request) {
        return operationHistoryService.listWidthTable(request, CASE_TABLE);
    }
}
