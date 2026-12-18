import type { AssetSystem } from '@/api/modules/case-management/assetSystems';

interface DirectoryNode {
  key: string;
  title: string;
  children?: DirectoryNode[];
}
export default function assetDirectory(systems: AssetSystem[], unclassifiedCount: number): DirectoryNode[] {
  const systemNodes = systems.map((system) => {
    const nodes = new Map(
      system.modules.map((module) => [
        module.id,
        { key: module.id, title: `${module.name} (${module.caseCount})`, children: [] as DirectoryNode[] },
      ])
    );
    const roots: DirectoryNode[] = [];
    system.modules.forEach((module) => {
      const node = nodes.get(module.id)!;
      const parent = nodes.get(module.parentId);
      if (parent) parent.children.push(node);
      else roots.push(node);
    });
    return { key: system.id, title: `${system.name} (${system.caseCount})`, children: roots };
  });
  return [
    { key: '__all__', title: '全部用例' },
    { key: '__unclassified__', title: `待人工分类 (${unclassifiedCount})` },
    ...systemNodes,
  ];
}
