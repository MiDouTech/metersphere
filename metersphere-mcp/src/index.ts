#!/usr/bin/env node
import { caseExportTools } from "./tools/caseExport.js";
import { readFileSync } from "node:fs";
import { bugTransferTools } from "./tools/bugTransfer.js";
import { caseLibraryTools } from "./tools/caseLibrary.js";
import { managedExecutionTools } from "./tools/managedExecution.js";
import { caseAssetTools } from "./tools/caseAssets.js";
import { businessAssetTools } from "./tools/businessAssets.js";
import { dataAssetTools } from "./tools/dataAssets.js";
import { findPreparationTool, rememberPreparationTool } from "./tools/preparationRecipe.js";
import { prepareDataTool } from "./tools/prepareData.js";
import { executionPackageTools } from "./tools/executionPackages.js";
import { executionFlowTools } from "./tools/executionFlow.js";
import { sharedConfigurationTools } from "./tools/sharedConfigurations.js";
import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { StdioServerTransport } from "@modelcontextprotocol/sdk/server/stdio.js";
import { nativeBatchSubmitTool, executionHistoryTool, executionPreflightTool, checkpointResumeTool, bugTransitionsTool,
  bugTransitionTool, testPlanUpdateTool, testPlanDisassociateTool, testPlanGetTool } from "./tools/maintenance.js";
import { loadConfig, MeterSphereClient, MsApiError } from "./client.js";
import { getFunctionalCaseTool } from "./tools/getFunctionalCase.js";
import { listModulesTool } from "./tools/listModules.js";
import { searchFunctionalCasesTool } from "./tools/searchFunctionalCases.js";
import { submitFunctionalResultTool } from "./tools/submitFunctionalResult.js";
import { submitFunctionalResultsBatchTool } from "./tools/submitFunctionalResultsBatch.js";
import { createProjectTool } from "./tools/createProject.js";
import { addProjectMembersTool } from "./tools/addProjectMembers.js";
import { searchProjectsTool } from "./tools/searchProjects.js";
import {
  batchCreateFunctionalCasesTool,
  createFunctionalCaseTool,
  createFunctionalModuleTool,
} from "./tools/caseWrite.js";
import {
  associateCaseReviewCasesTool,
  getCaseReviewTool,
  associateTestPlanCasesTool,
  createCaseReviewTool,
  createTestPlanTool,
  previewLinkedCaseReviewTool,
  confirmLinkedCaseReviewTool,
} from "./tools/planReview.js";
import {
  cancelExecutionTaskTool,
  createExecutionTaskTool,
  getExecutionEventsTool,
  getExecutionTaskTool,
  listTestPlanCasesTool,
  resolveExecutionScopeTool,
  resumeExecutionTaskTool,
  searchTestPlansTool,
} from "./tools/testPlanExecution.js";
import { createBugTool, getBugTool, getExecLogTool, relateBugCaseTool, searchBugsTool, updateBugTool, batchUpdateBugsTool } from "./tools/bugWrite.js";
import { readBugImageTool } from "./tools/bugImages.js";

import {testContextTool} from "./tools/testContext.js";
import {testKnowledgeTools} from "./tools/testKnowledge.js";
import {testResultTools} from "./tools/testResults.js";

type ToolDef = {
  name: string;
  description: string;
  inputSchema: Record<string, unknown>;
  handler: (client: MeterSphereClient, args: Record<string, unknown>) => Promise<{
    content: Array<{ type: "text"; text: string } | { type: "image"; data: string; mimeType: string }>;
    isError?: boolean;
  }>;
};

const tools: ToolDef[] = [
  testContextTool,
  ...testKnowledgeTools,
  ...testResultTools,
  findPreparationTool,
  rememberPreparationTool,
  prepareDataTool,
  ...dataAssetTools,
  ...executionPackageTools,
  ...executionFlowTools,
  ...sharedConfigurationTools,
  ...businessAssetTools,
  ...caseAssetTools,
  ...managedExecutionTools,
  ...caseLibraryTools,
  ...caseExportTools,
  ...bugTransferTools,
  executionHistoryTool, executionPreflightTool, checkpointResumeTool, bugTransitionsTool,
  bugTransitionTool, testPlanUpdateTool, testPlanDisassociateTool, testPlanGetTool,
  searchFunctionalCasesTool,
  getFunctionalCaseTool,
  listModulesTool,
  searchProjectsTool,
  createProjectTool,
  addProjectMembersTool,
  createFunctionalModuleTool,
  createFunctionalCaseTool,
  batchCreateFunctionalCasesTool,
  createTestPlanTool,
  associateTestPlanCasesTool,
  searchTestPlansTool,
  listTestPlanCasesTool,
  resolveExecutionScopeTool,
  createExecutionTaskTool,
  getExecutionTaskTool,
  getExecutionEventsTool,
  cancelExecutionTaskTool,
  resumeExecutionTaskTool,
  createCaseReviewTool,
  associateCaseReviewCasesTool,
  previewLinkedCaseReviewTool,
  confirmLinkedCaseReviewTool,
  getCaseReviewTool,
  searchBugsTool,
  getBugTool,
  readBugImageTool,
  createBugTool,
  updateBugTool,
  batchUpdateBugsTool,
  relateBugCaseTool,
  getExecLogTool,
];

async function main() {
  const config = loadConfig();
  const client = new MeterSphereClient(config);

  const server = new McpServer({
    name: "metersphere-mcp",
    version: JSON.parse(readFileSync(new URL("../package.json", import.meta.url), "utf8")).version,
  });

  // Tool discovery only. Authorization is enforced independently on every server call.
  const planNames = new Set([
    testContextTool.name, ...testKnowledgeTools.map(t=>t.name), ...testResultTools.map(t=>t.name),
    searchProjectsTool.name, searchTestPlansTool.name, "metersphere.functional.execution.evidence.upload",
    "metersphere.functional.execution.contract_v2", "metersphere.functional.execution.get",
    "metersphere.operation.get", "metersphere.executor.run", "metersphere.executor.evidence",
    "metersphere.case_asset.manage",
  ]);
  const visible = process.argv.slice(2).includes("--plan-tools") ? tools.filter(t=>planNames.has(t.name)) : tools;
  for (const tool of visible) {
    server.tool(tool.name, tool.description, tool.inputSchema, async (args) => {
      try {
        return await tool.handler(client, args as Record<string, unknown>);
      } catch (error) {
        if (error instanceof MsApiError) {
          return {
            isError: true,
            content: [
              {
                type: "text",
                text: JSON.stringify(
                  {
                    error: error.message,
                    status: error.status,
                    code: error.code,
                    traceId: error.traceId,
                  },
                  null,
                  2
                ),
              },
            ],
          };
        }
        const message = "请求失败，请检查连接或参数后重试；不要直接重复执行已提交的业务操作";
        return {
          isError: true,
          content: [{ type: "text", text: JSON.stringify({ error: message }, null, 2) }],
        };
      }
    });
  }

  const transport = new StdioServerTransport();
  await server.connect(transport);
}

main().catch((error) => {
  console.error(error);
  process.exit(1);
});
