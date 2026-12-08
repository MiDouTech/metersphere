package io.metersphere.api.controller;

import io.metersphere.api.domain.ApiDocShare;
import io.metersphere.api.dto.definition.ApiDocShareDetail;
import io.metersphere.api.dto.definition.request.*;
import io.metersphere.api.service.definition.ApiDocShareService;
import io.metersphere.sdk.constants.SessionConstants;
import io.metersphere.sdk.util.BeanUtils;
import io.metersphere.sdk.util.JSON;
import io.metersphere.system.base.BaseTest;
import io.metersphere.system.controller.handler.ResultHolder;
import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.jdbc.SqlConfig;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@AutoConfigureMockMvc
public class ApiDocShareControllerTests extends BaseTest {

	private static final String BASE_PATH = "/api/doc/share/";
	private final static String ADD = BASE_PATH + "add";
	private final static String UPDATE = BASE_PATH + "update";
	private final static String DELETE = BASE_PATH + "delete/";
	private final static String PAGE = BASE_PATH + "page";
	private final static String CHECK = BASE_PATH + "check";
	private final static String DETAIL = BASE_PATH + "detail/";
	private final static String MODULE_TREE = BASE_PATH + "module/tree";
	private final static String MODULE_COUNT = BASE_PATH + "module/count";
	private final static String EXPORT = BASE_PATH + "export/Swagger";
	private final static String GET_DETAIL = BASE_PATH + "get-detail/";
	private final static String GET_PLUGIN_SCRIPT = BASE_PATH + "plugin/script/";

	@Order(1)
	@Test
	@Sql(scripts = {"/dml/init_api_doc_share.sql"}, config = @SqlConfig(encoding = "utf-8", transactionMode = SqlConfig.TransactionMode.ISOLATED))
	public void addOrUpdate() throws Exception {
		ApiDocShareEditRequest request = new ApiDocShareEditRequest();
		request.setName("share-1");
		request.setProjectId(DEFAULT_PROJECT_ID);
		request.setApiRange("ALL");
		request.setIsPrivate(false);
		request.setPassword("123456");
		request.setAllowExport(true);
		request.setInvalidTime(0L);
		MvcResult mvcResult = this.requestPostWithOk(ADD, request).andReturn();
		String returnData = mvcResult.getResponse().getContentAsString(StandardCharsets.UTF_8);
		ResultHolder resultHolder = JSON.parseObject(returnData, ResultHolder.class);
		ApiDocShare docShare = JSON.parseObject(JSON.toJSONString(resultHolder.getData()), ApiDocShare.class);
		// check pwd
		ApiDocShareCheckRequest checkRequest = new ApiDocShareCheckRequest();
		checkRequest.setDocShareId(docShare.getId());
		checkRequest.setPassword("123456");
		String accessToken = shareAccessToken(this.requestPostWithOk(CHECK, checkRequest).andReturn());
		this.requestGetWithOk(DETAIL + docShare.getId());
		ApiDocShareModuleRequest moduleRequest = new ApiDocShareModuleRequest();
		moduleRequest.setShareId(docShare.getId());
		moduleRequest.setProjectId(DEFAULT_PROJECT_ID);
		moduleRequest.setOrgId(DEFAULT_ORGANIZATION_ID);
		this.requestPostWithShareAccess(MODULE_TREE, moduleRequest, accessToken).andExpect(status().isOk());
		this.requestGetWithShareAccess(GET_DETAIL + "doc-share-id", accessToken).andExpect(status().isOk());
		getPluginScript("doc-share-id", DEFAULT_ORGANIZATION_ID, accessToken).andExpect(status().isOk());
		ApiDocShareExportRequest exportRequest = new ApiDocShareExportRequest();
		BeanUtils.copyBean(exportRequest, moduleRequest);
		exportRequest.setFileId("share-export-file");
		exportRequest.setSelectAll(false);
		exportRequest.setSelectIds(List.of("outside-share"));
		this.requestPostWithShareAccess(EXPORT, exportRequest, accessToken)
				.andExpect(businessError(io.metersphere.sdk.util.Translator.get("no_permission_to_resource")));
		request.setId(docShare.getId());
		request.setName("share-2");
		request.setPassword(StringUtils.EMPTY);
		request.setApiRange("MODULE");
		request.setRangeMatchVal("module-1");
		request.setInvalidTime(System.currentTimeMillis() - 1);
		request.setInvalidUnit("HOUR");
		this.requestPostWithOk(UPDATE, request);
		this.requestPost(CHECK, checkRequest)
				.andExpect(businessError(io.metersphere.sdk.util.Translator.get("connection_expired")));
		this.requestGetWithOk(DETAIL + docShare.getId());
		this.requestPostWithShareAccess(MODULE_TREE, moduleRequest, accessToken)
				.andExpect(businessError(io.metersphere.sdk.util.Translator.get("connection_expired")));
		this.requestGetWithOk(DELETE + docShare.getId());
		// 不存在的ID
		this.requestGet(DELETE + "not-exist-id").andExpect(businessError(io.metersphere.sdk.util.Translator.get("api_doc_share.not_exist")));
	}

	@Order(2)
	@Test
	public void page() throws Exception {
		ApiDocShareEditRequest request = new ApiDocShareEditRequest();
		request.setName("share-2");
		request.setProjectId(DEFAULT_PROJECT_ID);
		request.setApiRange("ALL");
		request.setIsPrivate(false);
		request.setAllowExport(false);
		this.requestPost(ADD, request);
		request.setName("share-3");
		request.setInvalidTime(System.currentTimeMillis());
		request.setInvalidUnit("HOUR");
		request.setApiRange("MODULE");
		request.setRangeMatchVal("module-1");
		this.requestPostWithOk(ADD, request);
		request.setName("share-4");
		request.setInvalidTime(0L);
		request.setApiRange("PATH");
		request.setRangeMatchSymbol("EQUALS");
		request.setRangeMatchVal("path-1");
		MvcResult mvcResult = this.requestPostWithOk(ADD, request).andReturn();
		String returnData = mvcResult.getResponse().getContentAsString(StandardCharsets.UTF_8);
		ResultHolder resultHolder = JSON.parseObject(returnData, ResultHolder.class);
		ApiDocShare docShare = JSON.parseObject(JSON.toJSONString(resultHolder.getData()), ApiDocShare.class);
		ApiDocShareModuleRequest moduleRequest = new ApiDocShareModuleRequest();
		moduleRequest.setShareId(docShare.getId());
		moduleRequest.setProjectId(DEFAULT_PROJECT_ID);
		moduleRequest.setOrgId(DEFAULT_ORGANIZATION_ID);
		this.requestPostWithShareAccess(MODULE_COUNT, moduleRequest, publicShareAccessToken(docShare.getId()))
				.andExpect(status().isOk());
		request.setName("share-5");
		request.setRangeMatchSymbol("CONTAINS");
		MvcResult mvcResult1 = this.requestPostWithOk(ADD, request).andReturn();
		String returnData1 = mvcResult1.getResponse().getContentAsString(StandardCharsets.UTF_8);
		ResultHolder resultHolder1 = JSON.parseObject(returnData1, ResultHolder.class);
		ApiDocShare docShare1 = JSON.parseObject(JSON.toJSONString(resultHolder1.getData()), ApiDocShare.class);
		moduleRequest.setShareId(docShare1.getId());
		this.requestPostWithShareAccess(MODULE_COUNT, moduleRequest, publicShareAccessToken(docShare1.getId()))
				.andExpect(status().isOk());
		request.setName("share-6");
		request.setApiRange("TAG");
		request.setRangeMatchVal("tag-1,tag-2");
		MvcResult mvcResult2 = this.requestPostWithOk(ADD, request).andReturn();
		String returnData2 = mvcResult2.getResponse().getContentAsString(StandardCharsets.UTF_8);
		ResultHolder resultHolder2 = JSON.parseObject(returnData2, ResultHolder.class);
		ApiDocShare docShare2 = JSON.parseObject(JSON.toJSONString(resultHolder2.getData()), ApiDocShare.class);
		moduleRequest.setShareId(docShare2.getId());
		this.requestPostWithShareAccess(MODULE_COUNT, moduleRequest, publicShareAccessToken(docShare2.getId()))
				.andExpect(status().isOk());
		this.requestPost(ADD, request).andExpect(businessError(io.metersphere.sdk.util.Translator.get("api_doc_share.name_duplicate")));
		ApiDocSharePageRequest pageRequest = new ApiDocSharePageRequest();
		pageRequest.setProjectId(DEFAULT_PROJECT_ID);
		pageRequest.setCurrent(1);
		pageRequest.setPageSize(10);
		this.requestPostWithOk(PAGE, pageRequest);
	}

	private String shareAccessToken(MvcResult result) throws Exception {
		ResultHolder holder = JSON.parseObject(result.getResponse().getContentAsString(StandardCharsets.UTF_8), ResultHolder.class);
		return String.valueOf(holder.getData());
	}

	private String publicShareAccessToken(String shareId) throws Exception {
		MvcResult result = requestGetWithOk(DETAIL + shareId).andReturn();
		ResultHolder holder = JSON.parseObject(result.getResponse().getContentAsString(StandardCharsets.UTF_8), ResultHolder.class);
		ApiDocShareDetail detail = JSON.parseObject(JSON.toJSONString(holder.getData()), ApiDocShareDetail.class);
		return detail.getAccessToken();
	}

	private ResultActions requestPostWithShareAccess(String url, Object request, String accessToken) throws Exception {
		return mockMvc.perform(getPostRequestBuilder(url, request)
				.header(ApiDocShareService.ACCESS_TOKEN_HEADER, accessToken));
	}

	private ResultActions requestGetWithShareAccess(String url, String accessToken) throws Exception {
		return mockMvc.perform(getRequestBuilder(url)
				.header(ApiDocShareService.ACCESS_TOKEN_HEADER, accessToken));
	}

	private ResultActions getPluginScript(String id, String orgId, String accessToken) throws Exception {
		return mockMvc.perform(MockMvcRequestBuilders.get(GET_PLUGIN_SCRIPT + id + "/" + orgId)
				.header(SessionConstants.HEADER_TOKEN, sessionId)
				.header(SessionConstants.CSRF_TOKEN, csrfToken)
				.header(ApiDocShareService.ACCESS_TOKEN_HEADER, accessToken));
	}
}
