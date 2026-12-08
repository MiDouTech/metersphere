package io.metersphere.api.controller.definition;

import com.github.pagehelper.Page;
import com.github.pagehelper.PageHelper;
import io.metersphere.api.domain.ApiDocShare;
import io.metersphere.api.dto.definition.ApiDefinitionDTO;
import io.metersphere.api.dto.definition.ApiDocShareDTO;
import io.metersphere.api.dto.definition.ApiDocShareDetail;
import io.metersphere.api.dto.definition.request.*;
import io.metersphere.api.service.definition.ApiDocShareLogService;
import io.metersphere.api.service.definition.ApiDocShareService;
import io.metersphere.sdk.constants.PermissionConstants;
import io.metersphere.system.dto.sdk.BaseTreeNode;
import io.metersphere.system.log.annotation.Log;
import io.metersphere.system.log.constants.OperationLogType;
import io.metersphere.system.security.CheckOwner;
import io.metersphere.system.utils.PageUtils;
import io.metersphere.system.utils.Pager;
import io.metersphere.system.utils.SessionUtils;
import io.metersphere.validation.groups.Created;
import io.metersphere.validation.groups.Updated;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Parameters;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.lang3.StringUtils;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * @author song-cc-rock
 */
@RestController
@RequestMapping(value = "/api/doc/share")
@Tag(name = "接口测试-定义-分享")
public class ApiDocShareController {

	@Resource
	private ApiDocShareService apiDocShareService;

	@PostMapping(value = "/page")
	@Operation(summary = "接口测试-定义-分页获取分享列表")
	@RequiresPermissions(PermissionConstants.PROJECT_API_DEFINITION_SHARE)
	@CheckOwner(resourceId = "#request.getProjectId()", resourceType = "project")
	public Pager<List<ApiDocShareDTO>> page(@Validated @RequestBody ApiDocSharePageRequest request) {
		Page<Object> page = PageHelper.startPage(request.getCurrent(), request.getPageSize(),
				StringUtils.isNotBlank(request.getSortString()) ? request.getSortString() : "create_time desc");
		return PageUtils.setPageInfo(page, apiDocShareService.list(request));
	}

	@PostMapping(value = "/add")
	@Operation(summary = "接口测试-定义-新增分享")
	@RequiresPermissions(PermissionConstants.PROJECT_API_DEFINITION_SHARE)
	@CheckOwner(resourceId = "#request.getProjectId()", resourceType = "project")
	@Log(type = OperationLogType.ADD, expression = "#msClass.addLog(#request)", msClass = ApiDocShareLogService.class)
	public ApiDocShare add(@Validated({Created.class}) @RequestBody ApiDocShareEditRequest request) {
		return apiDocShareService.create(request, SessionUtils.getUserId());
	}

	@PostMapping(value = "/update")
	@Operation(summary = "接口测试-定义-更新分享")
	@RequiresPermissions(PermissionConstants.PROJECT_API_DEFINITION_SHARE)
	@CheckOwner(resourceId = "#request.getId()", resourceType = "api_doc_share")
	@Log(type = OperationLogType.UPDATE, expression = "#msClass.updateLog(#request)", msClass = ApiDocShareLogService.class)
	public ApiDocShare update(@Validated({Updated.class}) @RequestBody ApiDocShareEditRequest request) {
		return apiDocShareService.update(request, SessionUtils.getUserId());
	}

	@GetMapping("/delete/{id}")
	@Operation(summary = "接口测试-定义-删除分享")
	@Parameter(name = "id", description = "分享ID", schema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED))
	@RequiresPermissions(PermissionConstants.PROJECT_API_DEFINITION_SHARE)
	@CheckOwner(resourceId = "#id", resourceType = "api_doc_share")
	@Log(type = OperationLogType.DELETE, expression = "#msClass.deleteLog(#id)", msClass = ApiDocShareLogService.class)
	public void delete(@PathVariable String id) {
		apiDocShareService.delete(id);
	}

	@PostMapping("/check")
	@Operation(summary = "接口测试-定义-校验分享密码")
	public String delete(@Validated @RequestBody ApiDocShareCheckRequest request) {
		return apiDocShareService.check(request);
	}

	@GetMapping("/detail/{id}")
	@Operation(summary = "接口测试-定义-分享-查看链接")
	@Parameter(name = "id", description = "分享ID", schema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED))
	public ApiDocShareDetail detail(@PathVariable String id) {
		return apiDocShareService.detail(id);
	}

	@PostMapping("/module/tree")
	@Operation(summary = "接口测试-定义-分享-模块树")
	public List<BaseTreeNode> getShareDocTree(@Validated @RequestBody ApiDocShareModuleRequest request,
			@RequestHeader(ApiDocShareService.ACCESS_TOKEN_HEADER) String accessToken) {
		return apiDocShareService.getShareTree(request, accessToken);
	}

	@PostMapping("/module/count")
	@Operation(summary = "接口测试-定义-分享-模块树数量")
	public Map<String, Long> getShareDocTreeCount(@Validated @RequestBody ApiDocShareModuleRequest request,
			@RequestHeader(ApiDocShareService.ACCESS_TOKEN_HEADER) String accessToken) {
		return apiDocShareService.getShareTreeCount(request, accessToken);
	}

	@PostMapping("/export/{type}")
	@Operation(summary = "接口测试-定义-分享-导出")
	@Parameter(name = "type", description = "导出类型", schema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED))
	public String export(@RequestBody ApiDocShareExportRequest request, @PathVariable String type,
			@RequestHeader(ApiDocShareService.ACCESS_TOKEN_HEADER) String accessToken) {
		return apiDocShareService.export(request, type, accessToken);
	}

	@GetMapping("/stop/{taskId}")
	@Operation(summary = "接口测试-定义-分享-导出-停止导出")
	@Parameter(name = "taskId", description = "导出任务ID", schema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED))
	public void caseStopExport(@PathVariable String taskId,
			@RequestHeader(ApiDocShareService.ACCESS_TOKEN_HEADER) String accessToken) {
		apiDocShareService.stopExport(taskId, accessToken);
	}

	@GetMapping(value = "/download/file/{projectId}/{fileId}")
	@Operation(summary = "接口测试-定义-分享-导出-下载文件")
	@Parameters({
			@Parameter(name = "projectId", description = "项目ID", schema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED)),
			@Parameter(name = "fileId", description = "文件ID", schema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED))
	})
	public void downloadImgById(@PathVariable String projectId, @PathVariable String fileId,
			@RequestHeader(ApiDocShareService.ACCESS_TOKEN_HEADER) String accessToken,
			HttpServletResponse httpServletResponse) {
		apiDocShareService.downloadFile(projectId, fileId, accessToken, httpServletResponse);
	}

	@GetMapping(value = "/get-detail/{id}")
	@Operation(summary = "接口测试-接口管理-获取接口详情")
	@Parameter(name = "id", description = "接口定义ID", schema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED))
	public ApiDefinitionDTO get(@PathVariable String id,
			@RequestHeader(ApiDocShareService.ACCESS_TOKEN_HEADER) String accessToken) {
		return apiDocShareService.getDefinition(id, accessToken);
	}

	@GetMapping("/plugin/script/{id}/{orgId}")
	@Operation(summary = "获取定义的插件脚本")
	@Parameters({
			@Parameter(name = "id", description = "接口定义ID", schema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED)),
			@Parameter(name = "orgId", description = "组织ID", schema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED))
	})
	public Object getApiProtocolScript(@PathVariable String id, @PathVariable String orgId,
			@RequestHeader(ApiDocShareService.ACCESS_TOKEN_HEADER) String accessToken) {
		return apiDocShareService.getApiProtocolScript(id, accessToken);
	}

}
