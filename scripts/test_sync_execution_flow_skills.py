import importlib.util
import tempfile
import unittest
from pathlib import Path

spec = importlib.util.spec_from_file_location('sync', Path(__file__).with_name('sync-execution-flow-skills.py'))
sync = importlib.util.module_from_spec(spec)
spec.loader.exec_module(sync)

class SynchronizationTests(unittest.TestCase):
    def test_preflight_rejects_corrupt_markers_without_touching_other_skills(self):
        for corrupt in [sync.END + sync.START, sync.START + sync.END + sync.START + sync.END]:
            with self.subTest(corrupt=corrupt), tempfile.TemporaryDirectory() as temp:
                root = Path(temp)
                guide = root / 'guide.md'
                guide.write_text('shared protocol', encoding='utf-8')
                targets = []
                for skill, relative in sync.TARGETS:
                    target = root / skill / relative
                    target.parent.mkdir(parents=True, exist_ok=True)
                    target.write_text('original', encoding='utf-8')
                    targets.append(target)
                targets[-1].write_text(corrupt, encoding='utf-8')
                with self.assertRaises(ValueError):
                    sync.synchronize(root, guide, True)
                self.assertEqual('original', targets[0].read_text(encoding='utf-8'))
                self.assertFalse((root / sync.TARGETS[0][0] / 'references/execution-flow-v1.md').exists())

    def test_dry_run_and_repeated_apply_preserve_unrelated_content(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            guide = root / 'guide.md'
            guide.write_text('shared protocol', encoding='utf-8')
            for skill, relative in sync.TARGETS:
                target = root / skill / relative
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_text('unrelated guidance', encoding='utf-8')
            self.assertTrue(all(e['changed'] for e in sync.synchronize(root, guide)))
            sync.synchronize(root, guide, True)
            self.assertFalse(any(e['changed'] for e in sync.synchronize(root, guide, True)))
            for skill, relative in sync.TARGETS:
                self.assertTrue((root / skill / relative).read_text(encoding='utf-8').startswith('unrelated guidance'))

if __name__ == '__main__':
    unittest.main()
