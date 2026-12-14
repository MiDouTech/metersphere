"""Synchronize only this protocol's marked block and reference; dry-run by default."""
import argparse
import hashlib
import json
from pathlib import Path

TARGETS = [
    ('agent-test-assistant', 'SKILL.md'),
    ('msp-business-asset-management', 'references/execution-lifecycle.md'),
    ('msp-business-asset-management', 'references/execution-reuse.md'),
    ('web-test-cache-first', 'SKILL.md'),
    ('visual-ui-testing', 'SKILL.md'),
]
START = '<!-- EXECUTION_FLOW_V1:START -->'
END = '<!-- EXECUTION_FLOW_V1:END -->'

def synchronize(root: Path, guide: Path, apply: bool = False):
    source = guide.read_text(encoding='utf-8')
    changes = []
    for skill, relative in TARGETS:
        target = root / skill / relative
        original = target.read_text(encoding='utf-8')  # preflight all files before any write
        ref = root / skill / 'references/execution-flow-v1.md'
        link = 'execution-flow-v1.md' if relative.startswith('references/') else 'references/execution-flow-v1.md'
        block = f'{START}\n## 执行完整度与流畅度\n\n实际测试按需读取[执行流程协议v1]({link})。只在自然边界处理建议；合理复核和等待继续，局部阻塞保存后推进独立项并检查回补，不以重复提醒或跳过缩减范围。新能力需发现并真实接入，不将辅助模块存在冒充自动控制。\n{END}'
        if original.count(START) != original.count(END) or original.count(START) > 1 or (START in original and original.index(START) > original.index(END)):
            raise ValueError(f'Invalid protocol markers in {target}')
        if START in original:
            before, remainder = original.split(START, 1)
            _, after = remainder.split(END, 1)
            updated = before + block + after
        else:
            updated = original.rstrip() + '\n\n' + block + '\n'
        changes.append((target, original, updated))
        current_ref = ref.read_text(encoding='utf-8') if ref.exists() else ''
        changes.append((ref, current_ref, source))
    # Two skill references share a protocol file. Collapse identical changes deterministically.
    unique = {str(target): (target, old, new) for target, old, new in changes}
    manifest = []
    for target, old, new in unique.values():
        manifest.append({'path': str(target), 'beforeHash': hashlib.sha256(old.encode()).hexdigest(), 'afterHash': hashlib.sha256(new.encode()).hexdigest(), 'changed': old != new})
    if apply:
        for target, old, new in unique.values():
            if old != new:
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_text(new, encoding='utf-8')
    return manifest

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--root', type=Path, default=Path.home() / '.codex/skills')
    parser.add_argument('--guide', type=Path, default=Path(__file__).resolve().parents[1] / 'docs/agent-guides/execution-flow-v1.md')
    parser.add_argument('--apply', action='store_true')
    args = parser.parse_args()
    print(json.dumps(synchronize(args.root, args.guide, args.apply), ensure_ascii=False, indent=2))
