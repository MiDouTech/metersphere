"""Portable MSP package transport. No third-party dependency and no model calls.

Credentials: MSP_URL / MSP_TOKEN environment variables. Packages are restored only;
running downloaded code requires the explicit run subcommand in an authorized task.
"""
import argparse
import base64
import hashlib
import io
import json
import os
import shutil
import stat
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
import zipfile
from pathlib import Path, PurePosixPath


def digest(data):
    return hashlib.sha256(data).hexdigest()


def atomic_json(path, value):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_name(path.name + '.' + uuid.uuid4().hex + '.tmp')
    try:
        with temporary.open('x', encoding='utf-8') as target:
            json.dump(value, target, ensure_ascii=False, indent=2)
        os.replace(temporary, path)
    finally:
        temporary.unlink(missing_ok=True)


class Journal:
    def __init__(self, path):
        self.path = Path(path)
        self.data = json.loads(self.path.read_text(encoding='utf-8')) if self.path.exists() else {}

    def request_id(self, operation, args, fresh=False):
        key = operation + ':' + digest(json.dumps(args, sort_keys=True, separators=(',', ':')).encode())
        if fresh or key not in self.data:
            self.data[key] = str(uuid.uuid4())
            atomic_json(self.path, self.data)
        return self.data[key]


class Msp:
    def __init__(self, project):
        self.project = project
        self.base = os.environ.get('MSP_URL', '').rstrip('/')
        self.token = os.environ.get('MSP_TOKEN', '')
        parsed = urllib.parse.urlparse(self.base)
        if parsed.scheme != 'https' or not parsed.hostname or parsed.username or parsed.password or not self.token:
            raise ValueError('Set an HTTPS MSP_URL and MSP_TOKEN in the authorized environment')

    def call(self, action, args):
        request = urllib.request.Request(self.base + '/api/mcp', method='POST',
            data=json.dumps({'jsonrpc': '2.0', 'id': str(uuid.uuid4()), 'method': 'tools/call',
                             'params': {'name': 'metersphere.' + action, 'arguments': args}}).encode(),
            headers={'Authorization': 'Bearer ' + self.token, 'Content-Type': 'application/json', 'X-MS-PROJECT': self.project})
        # Do not follow redirects with credentials to another origin.
        class NoRedirect(urllib.request.HTTPRedirectHandler):
            def redirect_request(self, req, fp, code, msg, headers, newurl):
                return None
        try:
            with urllib.request.build_opener(NoRedirect).open(request, timeout=60) as response:
                body = json.load(response)
        except (urllib.error.URLError, TimeoutError):
            raise RuntimeError('MSP response unknown; preserve the journal and retry the identical request') from None
        if 'data' in body and 'result' not in body:
            body = body['data']
        result = body.get('result', {})
        if body.get('error') or result.get('isError'):
            raise RuntimeError('MSP rejected the operation; inspect the authorized tool response and trace')
        structured = result.get('structuredContent')
        if structured is None:
            blocks = [block['text'] for block in result.get('content', []) if block.get('type') == 'text']
            if not blocks:
                raise RuntimeError('MSP returned no structured result')
            structured = json.loads(blocks[0])
        return structured.get('result', structured) if isinstance(structured, dict) else structured


def extract_bundle(data, destination, entrypoint):
    destination = Path(destination).resolve()
    if destination.exists():
        raise ValueError('Restore into a new directory; existing content is preserved')
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        entries = archive.infolist()
        if not entries or len(entries) > 1000 or sum(item.file_size for item in entries) > 50 * 1024 * 1024:
            raise ValueError('Bundle exceeds extraction limits')
        names = set()
        for item in entries:
            name = item.filename.rstrip('/')
            parts = name.split('/')
            if not name or name.startswith('/') or '\\' in name or ':' in name or any(part in ('', '.', '..') for part in parts):
                raise ValueError('Bundle contains an unsafe path')
            if name in names or stat.S_ISLNK(item.external_attr >> 16):
                raise ValueError('Duplicate paths and symbolic links are not supported')
            names.add(name)
            if not (destination / name).resolve().is_relative_to(destination):
                raise ValueError('Bundle path escapes destination')
        if entrypoint not in names or PurePosixPath(entrypoint).is_absolute():
            raise ValueError('Declared entrypoint is missing')
        destination.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(dir=destination.parent, prefix='msp-restore-') as temporary:
            for item in entries:
                target = Path(temporary) / item.filename
                if item.is_dir():
                    target.mkdir(parents=True, exist_ok=True)
                else:
                    target.parent.mkdir(parents=True, exist_ok=True)
                    with archive.open(item) as source, target.open('xb') as output:
                        shutil.copyfileobj(source, output)
            os.replace(temporary, destination)


def restore(client, project, version, destination):
    metadata = client.call('execution_package.get', {'projectId': project, 'versionId': version})
    expected = metadata.get('bundleHash')
    if not expected:
        raise ValueError('Version has no bundle')
    content = bytearray()
    offset = 0
    while True:
        part = client.call('execution_package.download', {'projectId': project, 'versionId': version, 'offset': offset})
        chunk = base64.b64decode(part['base64'], validate=True)
        if part['sha256'] != expected or part['nextOffset'] != offset + len(chunk) or len(content) + len(chunk) > 10 * 1024 * 1024:
            raise ValueError('Bundle transfer changed or exceeded limits')
        content.extend(chunk)
        offset = part['nextOffset']
        if part['eof']:
            break
        if not chunk:
            raise ValueError('Bundle transfer made no progress')
    if digest(content) != expected:
        raise ValueError('Bundle integrity check failed')
    extract_bundle(content, destination, metadata['manifest']['entrypoint'])
    atomic_json(Path(destination) / '.msp-package.json', metadata)
    return {'versionId': version, 'sha256': expected, 'restored': True}


def upload(client, project, version, bundle, journal):
    data = Path(bundle).read_bytes()
    args = {'projectId': project, 'versionId': version, 'size': len(data), 'sha256': digest(data)}
    args['requestId'] = journal.request_id('prepare', args)
    prepared = client.call('execution_package.upload_prepare', args)
    if prepared.get('expireTime', float('inf')) <= time.time() * 1000:
        # Explicit expiry is known state, unlike a timeout; start a new transport attempt.
        unchanged = {key: value for key, value in args.items() if key != 'requestId'}
        args['requestId'] = journal.request_id('prepare', unchanged, fresh=True)
        prepared = client.call('execution_package.upload_prepare', args)
    for offset in range(0, len(data), 65536):
        chunk = data[offset:offset + 65536]
        args = {'projectId': project, 'uploadId': prepared['uploadId'], 'offset': offset,
                'base64': base64.b64encode(chunk).decode(), 'sha256': digest(chunk)}
        args['requestId'] = journal.request_id('chunk', args)
        client.call('execution_package.upload_chunk', args)
    args = {'projectId': project, 'uploadId': prepared['uploadId']}
    args['requestId'] = journal.request_id('complete', args)
    return client.call('execution_package.upload_complete', args)


def build_command(manifest, directory, parameters):
    directory = Path(directory).resolve()
    entry = (directory / manifest['entrypoint']).resolve()
    if not entry.is_relative_to(directory) or not entry.is_file():
        raise ValueError('Invalid package entrypoint')
    engine = manifest['engine']
    if engine == 'PLAYWRIGHT':
        executable = shutil.which('npx.cmd' if os.name == 'nt' else 'npx')
        if not executable:
            raise ValueError('Node/npm runtime is unavailable')
        command = [executable, '--no-install', 'playwright', 'test', str(entry)]
    elif engine == 'ANDROID_ACCESSIBILITY' and entry.suffix == '.json':
        serial = parameters.get('serial')
        if not isinstance(serial, str) or not serial.strip():
            raise ValueError('Android execution requires an explicit device serial')
        runner = (directory / manifest.get('flowRunner', '')).resolve()
        if not runner.is_relative_to(directory) or not runner.is_file() or runner.suffix != '.py':
            raise ValueError('Android flowRunner must be a bundled Python adapter')
        command = [sys.executable, str(runner), '--serial', serial, '--flow', str(entry), '--output', str(directory / 'node-flow-result.json')]
        if parameters.get('adb'):
            command.extend(['--adb', str(parameters['adb'])])
        if parameters.get('port'):
            command.extend(['--port', str(parameters['port'])])
    elif engine in ('PYWINAUTO', 'ANDROID_ACCESSIBILITY', 'IOS') and entry.suffix == '.py':
        command = [sys.executable, str(entry)]
    else:
        raise ValueError('No compatible deterministic adapter for this entrypoint')
    return command


def run_package(directory, parameters):
    directory = Path(directory).resolve()
    metadata = json.loads((directory / '.msp-package.json').read_text(encoding='utf-8'))
    parameter_values = json.loads(Path(parameters).read_text(encoding='utf-8-sig'))
    command = build_command(metadata['manifest'], directory, parameter_values)
    environment = os.environ.copy()
    environment.pop('MSP_TOKEN', None)
    environment['AI_TEST_PARAMETERS_FILE'] = str(Path(parameters).resolve())
    return subprocess.run(command, cwd=directory, env=environment, check=False).returncode


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='action', required=True)
    for action in ('restore', 'upload'):
        command = commands.add_parser(action)
        command.add_argument('--project', required=True)
        command.add_argument('--version', required=True)
        command.add_argument('--directory' if action == 'restore' else '--bundle', required=True)
        if action == 'upload':
            command.add_argument('--journal', required=True)
    command = commands.add_parser('run')
    command.add_argument('--directory', required=True)
    command.add_argument('--parameters', required=True)
    args = parser.parse_args()
    if args.action == 'run':
        return run_package(args.directory, args.parameters)
    client = Msp(args.project)
    result = restore(client, args.project, args.version, args.directory) if args.action == 'restore' else upload(client, args.project, args.version, args.bundle, Journal(args.journal))
    print(json.dumps(result, ensure_ascii=False))
    return 0


if __name__ == '__main__':
    try:
        sys.exit(main())
    except (ValueError, RuntimeError, OSError, zipfile.BadZipFile) as error:
        print(str(error) if isinstance(error, (ValueError, RuntimeError)) else 'Local transport failed; preserve the journal and inspect the local environment', file=sys.stderr)
        sys.exit(1)
