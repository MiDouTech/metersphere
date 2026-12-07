import { reactive } from 'vue';

const scope = reactive({ currentProjectId: 'p', currentOrgId: 'org' });
export default function useFixtureScope() {
  return scope;
}
