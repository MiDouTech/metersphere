"""Verify that the packaged application contains this checkout's final classes and UI."""
import hashlib
import io
import json
import re
import zipfile
from pathlib import Path

root = Path(__file__).resolve().parents[3]
proof = Path(__file__).resolve().parent
sha = lambda value: hashlib.sha256(value).hexdigest()
apps = [p for p in (root / 'backend/app/target').glob('*.jar') if p.is_file()]
assert apps, 'No packaged application'
app = max(apps, key=lambda p: p.stat().st_mtime)
result = {'application': str(app.relative_to(root)), 'sha256': sha(app.read_bytes()), 'checks': {}}
with zipfile.ZipFile(app) as archive:
    index = (root / 'frontend/dist/index.html').read_bytes()
    assert archive.read('BOOT-INF/classes/static/index.html') == index, 'Embedded frontend is stale'
    result['checks']['frontendIndex'] = sha(index)
    agent_name = next(n for n in archive.namelist() if n.startswith('BOOT-INF/lib/metersphere-agent-integration-') and n.endswith('.jar'))
    with zipfile.ZipFile(io.BytesIO(archive.read(agent_name))) as agent:
        for name in ['AgentRunLifecycleService', 'AgentRunKnowledgeJobService', 'AgentRunPresentation', 'BusinessReuseRecordService', 'AgentCaseImportService']:
            entry = f'io/metersphere/agent/service/{name}.class'
            compiled = (root / 'backend/services/agent-integration/target/classes' / entry).read_bytes()
            assert agent.read(entry) == compiled, f'Stale packaged class: {name}'
            result['checks'][name] = sha(compiled)
    domain_name = next(n for n in archive.namelist() if n.startswith('BOOT-INF/lib/metersphere-domain-') and n.endswith('.jar'))
    migration = 'migration/3.7.2/ddl/V3.7.2_172__agent_run_closure.sql'
    with zipfile.ZipFile(io.BytesIO(archive.read(domain_name))) as domain:
        source = (root / 'backend/framework/domain/src/main/resources' / migration).read_bytes()
        assert domain.read(migration) == source, 'Migration missing or stale'
        result['checks']['migration172'] = sha(source)
    record_file = next((root / 'frontend/dist/assets').glob('reuse-records-*.js'))
    record_code = record_file.read_text(encoding='utf-8')
    assert '存在测试失败' in record_code and '这里保存每次执行的事实' in record_code, 'Record bundle predates final UI'
    assert re.search(r'async function \w+\(\)\{const \w+=\+\+\w+;.{0,1000}url:"/reuse-records"', record_code), 'List refresh still captures detail generation'
    entry = 'BOOT-INF/classes/static/assets/' + record_file.name
    assert archive.read(entry) == record_file.read_bytes(), 'Embedded record bundle is stale'
    result['checks']['recordBundle'] = sha(record_file.read_bytes())
result['status'] = 'VERIFIED'
(proof / 'artifact-verification.json').write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding='utf-8')
print(json.dumps({'status': result['status'], 'checks': len(result['checks']), 'applicationSha256': result['sha256']}))
