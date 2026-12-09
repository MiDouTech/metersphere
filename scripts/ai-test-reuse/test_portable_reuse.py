import io
import tempfile
import unittest
import zipfile
from pathlib import Path
import portable_reuse


class PortableReuseTests(unittest.TestCase):
    def archive(self, name, content=b'print("verified locally")'):
        out = io.BytesIO()
        with zipfile.ZipFile(out, 'w') as archive:
            archive.writestr(name, content)
        return out.getvalue()

    def test_extract_restores_entry_and_rejects_escape_before_writing(self):
        with tempfile.TemporaryDirectory() as root:
            dest = Path(root) / 'restore'
            portable_reuse.extract_bundle(self.archive('flow.py'), dest, 'flow.py')
            self.assertTrue((dest / 'flow.py').is_file())
            with self.assertRaises(ValueError):
                portable_reuse.extract_bundle(self.archive('../escape.py'), Path(root) / 'bad', '../escape.py')
            self.assertFalse((Path(root) / 'escape.py').exists())

    def test_symlink_rejected(self):
        out = io.BytesIO()
        with zipfile.ZipFile(out, 'w') as archive:
            info = zipfile.ZipInfo('flow.py')
            info.create_system = 3
            info.external_attr = (0o120777 << 16)
            archive.writestr(info, 'outside')
        with tempfile.TemporaryDirectory() as root:
            with self.assertRaises(ValueError):
                portable_reuse.extract_bundle(out.getvalue(), Path(root) / 'bad', 'flow.py')

    def test_state_journal_survives_reload(self):
        with tempfile.TemporaryDirectory() as root:
            path = Path(root) / 'journal.json'
            first = portable_reuse.Journal(path)
            request = first.request_id('upload', {'versionId': 'v'})
            second = portable_reuse.Journal(path)
            self.assertEqual(request, second.request_id('upload', {'versionId': 'v'}))
            self.assertNotEqual(request, second.request_id('upload', {'versionId': 'v2'}))

    def test_android_adapter_requires_explicit_device_and_uses_bundled_flow_runner(self):
        with tempfile.TemporaryDirectory() as root:
            directory = Path(root)
            (directory / 'flow.json').write_text('{}', encoding='utf-8')
            (directory / 'run_flow.py').write_text('pass', encoding='utf-8')
            manifest = {'engine': 'ANDROID_ACCESSIBILITY', 'entrypoint': 'flow.json', 'flowRunner': 'run_flow.py'}
            with self.assertRaises(ValueError):
                portable_reuse.build_command(manifest, directory, {})
            command = portable_reuse.build_command(manifest, directory, {'serial': 'test-device'})
            self.assertIn('--serial', command)
            self.assertIn('test-device', command)
            self.assertIn(str(directory / 'flow.json'), command)


if __name__ == '__main__':
    unittest.main()
