import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(fileURLToPath(new URL('.', import.meta.url)), '..');
const read = (file) => readFileSync(resolve(root, file), 'utf8');
const failures = [];

const requireText = (source, expected, message) => {
  if (!source.includes(expected)) failures.push(message);
};

const permission = read('src/hooks/usePermission.ts');
requireText(
  permission,
  'route.meta?.adminOnly && !userStore.isAdmin',
  'Admin-only routes must be rejected by the shared route and menu permission check.'
);

const agentRoutes = read('src/router/routes/modules/agent.ts');
requireText(agentRoutes, "redirect: '/execution/tasks'", 'Legacy Agent routes must redirect to execution.');
requireText(agentRoutes, 'hideInMenu: true', 'Legacy Agent entries must stay hidden.');
const assetRoutes = read('src/router/routes/modules/testAsset.ts');
requireText(assetRoutes, 'roles: readRoles', 'Test assets require resource permissions.');
['BUSINESS_ASSET:READ', 'CASE_ASSET:READ', 'PROJECT_ENVIRONMENT:READ'].forEach((role) => {
  requireText(assetRoutes, role, `Missing asset permission ${role}`);
});
[
  [
    'caseManagement',
    'CASE_MANAGEMENT_CASE_GENERATE',
    'redirect: { name: CaseManagementRouteEnum.CASE_MANAGEMENT_CASE, query: {} }',
  ],
  ['execution', 'CASE_MANAGEMENT_AUTOMATION_EXECUTION', "roles: ['AI_EXECUTION:READ']"],
].forEach(([file, name, roles]) => {
  const routes = read(`src/router/routes/modules/${file}.ts`);
  const start = routes.indexOf(`name: CaseManagementRouteEnum.${name}`);
  requireText(
    start < 0 ? '' : routes.slice(start, routes.indexOf('\n    },', start)),
    roles,
    `${name} permissions changed`
  );
});

const drawer = read('src/views/case-management/components/addDefectDrawer/index.vue');
requireText(
  drawer,
  ':unmount-on-close="!props.preserveDraft"',
  'The defect form must stay mounted while a draft-preserving drawer is passively closed.'
);
requireText(
  drawer,
  'props.preserveDraft && draftInitialized.value && activeDraftKey.value === nextDraftKey',
  'Reopening the same case must reuse the initialized defect draft.'
);
requireText(drawer, '@footer-cancel="handleDrawerExplicitCancel"', 'Explicit cancel must clear the defect draft.');
requireText(drawer, '() => props.draftKey', 'A defect draft must be invalidated when the source case changes.');

const detail = read('src/views/case-management/caseManagementFeature/components/tabContent/tabDetail.vue');
requireText(detail, 'preserve-draft', 'Case execution details must opt in to defect draft preservation.');
requireText(detail, ':draft-key="detailForm.id"', 'Defect drafts must be isolated by case ID.');

const baseDrawer = read('src/components/pure/ms-drawer/index.vue');
requireText(baseDrawer, "emit('footerCancel')", 'The base drawer must distinguish explicit footer cancellation.');

if (failures.length) {
  // eslint-disable-next-line no-console
  console.error(`Admin and defect-draft contract verification failed:\n- ${failures.join('\n- ')}`);
  process.exit(1);
}

// eslint-disable-next-line no-console
console.log('Admin and defect-draft contract verification passed.');
