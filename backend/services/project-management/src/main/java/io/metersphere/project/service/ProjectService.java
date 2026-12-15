package io.metersphere.project.service;

import com.github.pagehelper.Page;
import com.github.pagehelper.PageHelper;
import io.metersphere.project.constants.ProjectMenuConstants;
import io.metersphere.project.domain.*;
import io.metersphere.project.dto.ProjectRequest;
import io.metersphere.project.mapper.ExtProjectMapper;
import io.metersphere.project.mapper.ProjectMapper;
import io.metersphere.project.mapper.ProjectTestResourcePoolMapper;
import io.metersphere.project.mapper.ProjectVersionMapper;
import io.metersphere.project.request.ProjectSwitchRequest;
import io.metersphere.project.request.ProjectPageRequest;
import io.metersphere.sdk.constants.InternalUserRole;
import io.metersphere.sdk.constants.PermissionConstants;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.sdk.util.BeanUtils;
import io.metersphere.sdk.util.CommonBeanFactory;
import io.metersphere.sdk.util.Translator;
import io.metersphere.system.domain.TestResourcePool;
import io.metersphere.system.domain.TestResourcePoolBlob;
import io.metersphere.system.domain.User;
import io.metersphere.system.domain.UserRoleRelationExample;
import io.metersphere.system.dto.ProjectDTO;
import io.metersphere.system.dto.sdk.OptionDTO;
import io.metersphere.system.dto.sdk.SessionUser;
import io.metersphere.system.dto.taskhub.ResourcePoolOptionsDTO;
import io.metersphere.system.dto.user.UserDTO;
import io.metersphere.system.dto.user.UserExtendDTO;
import io.metersphere.system.mapper.BaseUserMapper;
import io.metersphere.system.mapper.ExtSystemProjectMapper;
import io.metersphere.system.mapper.OrganizationMapper;
import io.metersphere.system.mapper.UserRoleRelationMapper;
import io.metersphere.system.service.BaseTaskHubService;
import io.metersphere.system.service.CommonProjectPoolService;
import io.metersphere.system.service.CommonProjectService;
import io.metersphere.system.service.UserLoginService;
import io.metersphere.system.utils.ServiceUtils;
import io.metersphere.system.utils.SessionUtils;
import io.metersphere.system.utils.PageUtils;
import io.metersphere.system.utils.Pager;
import jakarta.annotation.Resource;
import org.apache.commons.collections.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

@Service
@Transactional(rollbackFor = Exception.class)
public class ProjectService {
    @Resource
    private ProjectMapper projectMapper;
    @Resource
    private ProjectVersionMapper projectVersionMapper;
    @Resource
    private UserRoleRelationMapper userRoleRelationMapper;
    @Resource
    private ExtProjectMapper extProjectMapper;
    @Resource
    private UserLoginService userLoginService;
    @Resource
    private OrganizationMapper organizationMapper;
    @Resource
    private CommonProjectService commonProjectService;
    @Resource
    private CommonProjectPoolService commonProjectPoolService;
    @Resource
    private ProjectTestResourcePoolMapper projectTestResourcePoolMapper;
    @Resource
    private ExtSystemProjectMapper extSystemProjectMapper;
    @Resource
    private BaseUserMapper baseUserMapper;

    public static final Long ORDER_STEP = 5000L;
    @Resource
    private BaseTaskHubService baseTaskHubService;
    @Resource
    private JdbcTemplate jdbcTemplate;


    public List<Project> getUserProject(String organizationId, String userId) {
        checkOrg(organizationId);
        //查询用户当前的项目  如果存在默认排在第一个
        User user = baseUserMapper.selectById(userId);
        String projectId;
        if (user != null && StringUtils.isNotBlank(user.getLastProjectId())) {
            projectId = user.getLastProjectId();
        } else {
            projectId = null;
        }
        //判断用户是否是系统管理员
        List<Project> allProject = new ArrayList<>();
        UserRoleRelationExample userRoleRelationExample = new UserRoleRelationExample();
        userRoleRelationExample.createCriteria().andUserIdEqualTo(userId).andRoleIdEqualTo(InternalUserRole.ADMIN.getValue());
        if (userRoleRelationMapper.countByExample(userRoleRelationExample) > 0) {
            allProject = extProjectMapper.getAllProject(organizationId);
        } else {
            allProject = extProjectMapper.getUserProject(organizationId, userId);
        }
        List<Project> temp = allProject;
        return allProject.stream()
                .filter(project -> StringUtils.equals(project.getId(), projectId))
                .findFirst()
                .map(project -> {
                    temp.remove(project);
                    temp.add(0, project);
                    return temp;
                })
                .orElse(allProject);
    }

    public Pager<List<ProjectDTO>> pageUserProject(ProjectPageRequest request, String userId) {
        // Permission checks execute SQL too. Only the target list query may consume pagination.
        boolean viewAll = canViewAllProjects(userId);
        try (Page<Object> page = PageHelper.startPage(request.getCurrent(), request.getPageSize())) {
            List<ProjectDTO> projects = commonProjectService.buildUserInfo(
                    extProjectMapper.pageUserProject(request, userId, viewAll));
            projects.forEach(project -> project.setCanAddMember(SessionUtils.hasPermission(
                    null, project.getId(), PermissionConstants.PROJECT_USER_ADD)));
            return PageUtils.setPageInfo(page, projects);
        }
    }

    /**
     * Returns only projects that are both accessible to the current user and grant functional-case read.
     * The intersection is evaluated in SQL so PageHelper totals and pages cannot include unauthorized projects.
     */
    public Pager<List<ProjectDTO>> pageCaseAssetProject(ProjectPageRequest request, String userId) {
        boolean systemAdmin = isSystemAdmin(userId);
        try (Page<Object> page = PageHelper.startPage(request.getCurrent(), request.getPageSize())) {
            List<ProjectDTO> projects = commonProjectService.buildUserInfo(extProjectMapper.pageCaseAssetProject(
                    request, userId, systemAdmin, PermissionConstants.FUNCTIONAL_CASE_READ));
            return PageUtils.setPageInfo(page, projects);
        }
    }

    private boolean canViewAllProjects(String userId) {
        return isSystemAdmin(userId)
                || SessionUtils.hasPermission(null, null, PermissionConstants.SYSTEM_ORGANIZATION_PROJECT_READ);
    }

    private boolean isSystemAdmin(String userId) {
        UserRoleRelationExample example = new UserRoleRelationExample();
        example.createCriteria().andUserIdEqualTo(userId).andRoleIdEqualTo(InternalUserRole.ADMIN.getValue());
        return userRoleRelationMapper.countByExample(example) > 0;
    }

    @Resource
    private io.metersphere.system.service.PermissionUiService permissionUiService;

    private static final org.slf4j.Logger CONTEXT_LOG = org.slf4j.LoggerFactory.getLogger(ProjectService.class);

    // Never switch the shared session or persist the target as a user preference.
    public Map<String, Object> navigationContext(String id, String orgId, String userId) {
        String trace = java.util.UUID.randomUUID().toString();
        String phase = "validate";
        try {
            if (StringUtils.isBlank(userId) || !id.matches("[a-zA-Z0-9_-]{1,64}")
                    || (orgId != null && !orgId.matches("[a-zA-Z0-9_-]{1,64}"))) {
                return contextFailure(trace, phase, "INVALID_PROJECT_CONTEXT");
            }
            phase = "authorize";
            if (!canAccessProject(id, userId)) {
                return contextFailure(trace, phase, "PROJECT_ACCESS_DENIED");
            }
            var project = projectMapper.selectByPrimaryKey(id);
            if (project == null || !Boolean.TRUE.equals(project.getEnable()) || Boolean.TRUE.equals(project.getDeleted())) {
                return contextFailure(trace, phase, "PROJECT_UNAVAILABLE");
            }
            String targetOrg = project.getOrganizationId();
            if (orgId != null && !orgId.equals(targetOrg)) {
                return contextFailure(trace, phase, "INVALID_PROJECT_CONTEXT");
            }
            var org = organizationMapper.selectByPrimaryKey(targetOrg);
            if (org == null || !Boolean.TRUE.equals(org.getEnable()) || Boolean.TRUE.equals(org.getDeleted())) {
                return contextFailure(trace, phase, "PROJECT_UNAVAILABLE");
            }
            phase = "identity";
            var user = userLoginService.getUserDTO(userId);
            if (user == null || Boolean.TRUE.equals(user.getDeleted()) || !Boolean.TRUE.equals(user.getEnable())) {
                return contextFailure(trace, phase, "PROJECT_ACCESS_DENIED");
            }
            user.setLastOrganizationId(targetOrg);
            user.setLastProjectId(id);
            phase = "modules";
            var config = getProjectById(id);
            if (config == null || !targetOrg.equals(config.getOrganizationId())) {
                return contextFailure(trace, phase, "PROJECT_UNAVAILABLE");
            }
            phase = "permissions";
            return Map.of("status", "READY", "traceId", trace, "id", userId, "projectId", id,
                    "orgId", targetOrg, "moduleIds", config.getModuleIds(),
                    "userRoles", user.getUserRoles(), "userRoleRelations", user.getUserRoleRelations(),
                    "userRolePermissions", user.getUserRolePermissions(), "uiPermissions", permissionUiService.aggregate(user));
        } catch (RuntimeException ex) {
            Throwable root = org.springframework.core.NestedExceptionUtils.getMostSpecificCause(ex);
            if (root instanceof java.sql.SQLException sql) {
                String state = StringUtils.defaultString(sql.getSQLState());
                CONTEXT_LOG.warn("project_context trace={} sqlState={} code={}", trace,
                        state.matches("[A-Z0-9]{5}") ? state : "unknown", sql.getErrorCode());
            }
            CONTEXT_LOG.warn("project_context trace={} phase={} cause={}", trace, phase, root.getClass().getSimpleName());
            return contextFailure(trace, phase, "PERMISSION_LOAD_FAILED");
        }
    }

    private Map<String, Object> contextFailure(String trace, String phase, String status) {
        CONTEXT_LOG.warn("project_context trace={} phase={} status={}", trace, phase, status);
        return Map.of("traceId", trace, "status", status);
    }

    public boolean canAccessProject(String projectId, String userId) {
        return extProjectMapper.projectIsActive(projectId)
                && (canViewAllProjects(userId) || extProjectMapper.userHasProjectRelation(projectId, userId));
    }

    private void checkOrg(String organizationId) {
        if (organizationMapper.selectByPrimaryKey(organizationId) == null) {
            throw new MSException(Translator.get("organization_not_exist"));
        }
    }

    public UserDTO switchProject(ProjectSwitchRequest request, String currentUserId) {
        if (!StringUtils.equals(currentUserId, request.getUserId())) {
            throw new MSException(Translator.get("not_authorized"));
        }
        if (projectMapper.selectByPrimaryKey(request.getProjectId()) == null) {
            throw new MSException(Translator.get("project_not_exist"));
        }

        User user = new User();
        user.setId(request.getUserId());
        user.setLastProjectId(request.getProjectId());
        userLoginService.updateUser(user);
        UserDTO userDTO = userLoginService.getUserDTO(user.getId());
        SessionUser sessionUser = SessionUser.fromUser(userDTO, SessionUtils.getSessionId());
        SessionUtils.putUser(sessionUser);
        return sessionUser;
    }

    public ProjectDTO getProjectById(String id) {
        return commonProjectService.get(id);
    }

    public ProjectDTO update(ProjectRequest updateProjectDto, String updateUser) {
        Project existingProject = checkProjectNotExist(updateProjectDto.getId());
        boolean renamed = !StringUtils.equals(existingProject.getName(), updateProjectDto.getName());
        Map<String, Object> relatedCatalog = renamed ? getRelatedCaseAssetCatalog(updateProjectDto.getId()) : null;
        if (relatedCatalog != null && !Boolean.TRUE.equals(updateProjectDto.getConfirmAssetCatalogRename())) {
            throw new MSException("该项目已关联测试资产：" + relatedCatalog.get("name") + "，是否确认改名");
        }
        Project project = new Project();
        ProjectDTO projectDTO = new ProjectDTO();
        project.setId(updateProjectDto.getId());
        project.setName(updateProjectDto.getName());
        project.setDescription(updateProjectDto.getDescription());
        project.setOrganizationId(updateProjectDto.getOrganizationId());
        project.setEnable(updateProjectDto.getEnable());
        project.setUpdateUser(updateUser);
        project.setCreateUser(null);
        project.setCreateTime(null);
        project.setUpdateTime(System.currentTimeMillis());
        checkProjectExistByName(project);
        checkProjectNotExist(project.getId());
        projectDTO.setOrganizationName(organizationMapper.selectByPrimaryKey(updateProjectDto.getOrganizationId()).getName());
        BeanUtils.copyBean(projectDTO, project);

        projectMapper.updateByPrimaryKeySelective(project);
        if (relatedCatalog != null) synchronizeCatalogNameAfterProjectRename(relatedCatalog, project, updateUser);
        return projectDTO;
    }

    public Map<String, Object> getRelatedCaseAssetCatalog(String projectId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("SELECT c.id, c.name, c.manually_renamed manuallyRenamed, "
                + "c.hub_module_id hubModuleId, (SELECT COUNT(*) FROM case_asset_catalog_project_rel x WHERE x.catalog_id=c.id) relatedProjectCount "
                + "FROM case_asset_catalog_project_rel r JOIN case_asset_catalog c ON c.id=r.catalog_id AND c.deleted=b'0' "
                + "WHERE r.project_id=? LIMIT 1", projectId);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private void synchronizeCatalogNameAfterProjectRename(Map<String, Object> catalog, Project project, String operator) {
        Number count = (Number) catalog.get("relatedProjectCount");
        boolean manuallyRenamed = Boolean.TRUE.equals(catalog.get("manuallyRenamed"))
                || (catalog.get("manuallyRenamed") instanceof Number value && value.intValue() == 1);
        if (count == null || count.intValue() != 1 || manuallyRenamed) return;
        String normalized = project.getName().trim().replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
        long now = System.currentTimeMillis();
        jdbcTemplate.update("UPDATE case_asset_catalog SET name=?, normalized_name=?, update_user=?, update_time=? WHERE id=?",
                project.getName().trim(), normalized, operator, now, catalog.get("id"));
        jdbcTemplate.update("UPDATE functional_case_module SET name=?, update_user=?, update_time=? WHERE id=?",
                project.getName().trim(), operator, now, catalog.get("hubModuleId"));
    }

    private void checkProjectExistByName(Project project) {
        ProjectExample example = new ProjectExample();
        example.createCriteria().andNameEqualTo(project.getName()).andOrganizationIdEqualTo(project.getOrganizationId()).andIdNotEqualTo(project.getId());
        if (projectMapper.countByExample(example) > 0) {
            throw new MSException(Translator.get("project_name_already_exists"));
        }
    }

    public Project checkProjectNotExist(String id) {
        Project project = projectMapper.selectByPrimaryKey(id);
        if (project == null) {
            throw new MSException(Translator.get("project_is_not_exist"));
        }
        return project;
    }

    private List<String> getPoolIds(String projectId) {
        ProjectTestResourcePoolExample example = new ProjectTestResourcePoolExample();
        example.createCriteria().andProjectIdEqualTo(projectId);
        List<ProjectTestResourcePool> projectPools = projectTestResourcePoolMapper.selectByExample(example);
        return projectPools.stream().map(ProjectTestResourcePool::getTestResourcePoolId).toList();
    }

    public List<OptionDTO> getPoolOptions(String projectId) {
        List<TestResourcePool> pools = getPoolOption(projectId);
        return pools.stream().map(pool -> {
            OptionDTO option = new OptionDTO();
            option.setId(pool.getId());
            option.setName(pool.getName());
            return option;
        }).toList();
    }

    public static Project checkResourceExist(String id) {
        return ServiceUtils.checkResourceExist(Objects.requireNonNull(CommonBeanFactory.getBean(ProjectMapper.class)).selectByPrimaryKey(id), "permission.project.name");
    }

    /**
     * 获取指定项目的最新版本
     *
     * @param projectId 项目ID
     * @return 最新版本
     */
    public ProjectVersion getLatestVersion(String projectId) {
        ProjectVersionExample projectVersionExample = new ProjectVersionExample();
        projectVersionExample.createCriteria().andProjectIdEqualTo(projectId);
        return projectVersionMapper.selectByExample(projectVersionExample).getFirst();
    }

    public Long getNextOrder(Function<String, Long> getLastPosFunc, String projectId) {
        Long pos = getLastPosFunc.apply(projectId);
        return (pos == null ? 0 : pos) + ORDER_STEP;
    }

    public boolean hasPermission(String id, String userId) {
        boolean hasPermission = true;
        //判断用户是否是系统管理员
        UserRoleRelationExample userRoleRelationExample = new UserRoleRelationExample();
        userRoleRelationExample.createCriteria().andUserIdEqualTo(userId).andRoleIdEqualTo(InternalUserRole.ADMIN.getValue());
        if (userRoleRelationMapper.countByExample(userRoleRelationExample) > 0) {
            return hasPermission;
        }
        ProjectExample example = new ProjectExample();
        example.createCriteria().andIdEqualTo(id).andEnableEqualTo(true);
        if (CollectionUtils.isEmpty(projectMapper.selectByExample(example))) {
            return false;
        }
        userRoleRelationExample = new UserRoleRelationExample();
        userRoleRelationExample.createCriteria().andUserIdEqualTo(userId).andSourceIdEqualTo(id);
        if (CollectionUtils.isEmpty(userRoleRelationMapper.selectByExample(userRoleRelationExample))) {
            return false;
        }
        return hasPermission;
    }

    public List<UserExtendDTO> getMemberOption(String projectId, String keyword) {
        Project project = projectMapper.selectByPrimaryKey(projectId);
        if (project == null) {
            return new ArrayList<>();
        }
        return extSystemProjectMapper.getMemberByProjectId(projectId, keyword);
    }

    public List<Project> getUserProjectWidthModule(String organizationId, String module, String userId) {
        if (StringUtils.isBlank(module)) {
            throw new MSException(Translator.get("module.name.is.empty"));
        }
        String moduleName = null;
        if (StringUtils.equalsIgnoreCase(module, "API") || StringUtils.equalsIgnoreCase(module, "SCENARIO")) {
            moduleName = ProjectMenuConstants.MODULE_MENU_API_TEST;
        }
        if (StringUtils.equalsIgnoreCase(module, "FUNCTIONAL")) {
            moduleName = ProjectMenuConstants.MODULE_MENU_FUNCTIONAL_CASE;
        }
        if (StringUtils.equalsIgnoreCase(module, "BUG")) {
            moduleName = ProjectMenuConstants.MODULE_MENU_BUG;
        }
        if (StringUtils.equalsIgnoreCase(module, "TEST_PLAN")) {
            moduleName = ProjectMenuConstants.MODULE_MENU_TEST_PLAN;
        }
        if (StringUtils.isBlank(moduleName)) {
            throw new MSException(Translator.get("module.name.is.error"));
        }
        checkOrg(organizationId);
        //查询用户当前的项目  如果存在默认排在第一个
        User user = baseUserMapper.selectById(userId);
        String projectId;
        if (user != null && StringUtils.isNotBlank(user.getLastProjectId())) {
            projectId = user.getLastProjectId();
        } else {
            projectId = null;
        }
        //判断用户是否是系统管理员
        List<Project> allProject;
        UserRoleRelationExample userRoleRelationExample = new UserRoleRelationExample();
        userRoleRelationExample.createCriteria().andUserIdEqualTo(userId).andRoleIdEqualTo(InternalUserRole.ADMIN.getValue());
        if (userRoleRelationMapper.countByExample(userRoleRelationExample) > 0) {
            allProject = extProjectMapper.getAllProjectWidthModule(organizationId, moduleName);
        } else {
            allProject = extProjectMapper.getUserProjectWidthModule(organizationId, userId, moduleName);
        }
        List<Project> temp = allProject;
        return allProject.stream()
                .filter(project -> StringUtils.equals(project.getId(), projectId))
                .findFirst()
                .map(project -> {
                    temp.remove(project);
                    temp.add(0, project);
                    return temp;
                })
                .orElse(allProject);

    }

    /**
     * 获取项目下可用的资源池
     *
     * @param projectId 项目ID
     * @return 资源池列表
     */
    public List<TestResourcePool> getPoolOption(String projectId) {
        Project project = projectMapper.selectByPrimaryKey(projectId);
        if (project.getAllResourcePool()) {
            return commonProjectPoolService.getProjectAllPoolsByEffect(project);
        } else {
            return extProjectMapper.getResourcePoolOption(projectId, "api_test");
        }
    }

    /**
     * 获取项目下的资源池及节点下拉选项
     *
     * @param projectId
     * @return
     */
    public List<ResourcePoolOptionsDTO> getProjectResourcePoolOptions(String projectId) {
        List<TestResourcePool> pools = getAllPoolOption(projectId);
        if (CollectionUtils.isNotEmpty(pools)) {
            Map<String, List<TestResourcePoolBlob>> poolMap = baseTaskHubService.getPoolMap(pools);
            return baseTaskHubService.handleOptions(pools, poolMap);
        }
        return null;
    }

    private List<TestResourcePool> getAllPoolOption(String projectId) {
        Project project = projectMapper.selectByPrimaryKey(projectId);
        if (project.getAllResourcePool()) {
            return commonProjectPoolService.getOrgTestResourcePools(project.getOrganizationId(), false);
        } else {
            return extProjectMapper.getResourcePoolOption(projectId, "api_test");
        }
    }

}

