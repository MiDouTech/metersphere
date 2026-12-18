"""Exercises the CI entry point against real local Git objects, never the working repository."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / "backend/services/agent-integration/WhiteboxManifest.py"
SESSION = '<sessioninfo id="private-session" start="1" dump="2"/>'
SOURCE = ('<sourcefile name="Order.java"><line nr="2" mi="0" ci="1" mb="0" cb="0"/>'
          '</sourcefile>')
XML = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\r\n'
       '<!DOCTYPE report PUBLIC "-//JACOCO//DTD Report 1.1//EN" "report.dtd">'
       f'<report name="private-build">{SESSION}<package name="shop">{SOURCE}</package></report>').encode()


class ManifestTest(unittest.TestCase):
    def setUp(self):
        home = tempfile.TemporaryDirectory()
        self.addCleanup(home.cleanup)
        self.root = Path(home.name)
        self.repo = self.root / "project"
        self.repo.mkdir()
        self.env = {k: v for k,v in os.environ.items() if not k.startswith("GIT_")}
        self.env.update(GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=os.devnull,
                        GIT_AUTHOR_NAME="fixture", GIT_AUTHOR_EMAIL="fixture@example.invalid",
                        GIT_COMMITTER_NAME="fixture", GIT_COMMITTER_EMAIL="fixture@example.invalid")
        self.git("init", "--quiet")
        self.git("config", "core.autocrlf", "false")
        self.src = self.repo / "orders/src/main/java/shop"
        self.src.mkdir(parents=True)
        self.file = self.src / "Order.java"
        self.file.write_bytes(b"package shop;\nclass Order {\nint a;\nint b;\nint c;\n}\n")
        (self.src / "Old.java").write_bytes(b"package shop;\nclass Old {}\n")
        (self.src / "Deleted.java").write_bytes(b"package shop;\nclass Deleted {}\n")
        (self.repo / ".gitignore").write_bytes(b"target/\n")
        (self.repo / "pom.xml").write_text(
            '<project xmlns="urn:maven"><build><plugins><plugin><artifactId>jacoco-maven-plugin</artifactId>'
            '<configuration><excludes><exclude>shop/**/dto/**</exclude></excludes></configuration>'
            '</plugin></plugins></build></project>', encoding="utf-8")
        self.base = self.commit()
        self.file.write_bytes(b"package shop;\nclass Order {\nint changed; // PRIVATE-SOURCE\nint b;\n}\n")
        (self.src / "Old.java").rename(self.src / "Moved.java")
        (self.src / "Deleted.java").unlink()
        (self.src / "dto").mkdir()
        (self.src / "dto/Item.java").write_bytes(b"package shop.dto;\nclass Item {}")
        (self.src / "示例.java").write_bytes("package shop;\nclass 示例 {}\n".encode())
        elsewhere = self.repo / "different/src/main/java/shop"
        elsewhere.mkdir(parents=True)
        (elsewhere / "Order.java").write_bytes(b"package shop;\nclass Other {}\n")
        self.target = self.commit()
        self.xml = self.repo / "orders/target/site/jacoco/jacoco.xml"
        self.xml.parent.mkdir(parents=True)
        self.xml.write_bytes(XML)
        self.output = self.root / "private-output.json"

    def git(self, *args):
        return subprocess.check_output(["git", *args], cwd=self.repo, env=self.env,
                                       stderr=subprocess.DEVNULL).decode().strip()

    def commit(self):
        self.git("add", "--all")
        self.git("commit", "-q", "-m", "fixture")
        return self.git("rev-parse", "HEAD")

    def call(self, *extra, legacy=False, valid=True, ci=None):
        args = ["--module", "orders", "--base", "HEAD~1" if legacy else self.base, "--build", "job-42",
                "--output", str(self.output)]
        if not legacy:
            args += ["--target", self.target]
        if ci:
            args = ["--module", "orders", "--ci", ci, "--output", str(self.output)]
        proc = subprocess.run([sys.executable, "-B", str(SCRIPT), *args, *extra], cwd=self.repo,
                              capture_output=True, env=self.env,
                              timeout=int(os.environ.get("MS_WHITEBOX_TEST_TIMEOUT_SECONDS", "40")))
        for secret in (b"PRIVATE-SOURCE", b"private-session", b"private-output", b"private-build",
                       b"secret-argument", b"Traceback"):
            self.assertNotIn(secret, proc.stdout + proc.stderr)
        self.assertFalse(proc.stdout)
        if not valid:
            self.assertNotEqual(proc.returncode, 0)
            return
        self.assertEqual(proc.returncode, 0, proc.stderr)
        return json.loads(self.output.read_text(encoding="utf-8"))

    def test_ci_template_picks_up_new_commits(self):
        for policy, base, target, build in (
            ("gitlab-push", "CI_COMMIT_BEFORE_SHA", "CI_COMMIT_SHA", "CI_JOB_ID"),
            ("gitlab-mr", "CI_MERGE_REQUEST_DIFF_BASE_SHA", "CI_COMMIT_SHA", "CI_JOB_ID"),
            ("jenkins", "GIT_PREVIOUS_SUCCESSFUL_COMMIT", "GIT_COMMIT", "BUILD_TAG"),
            ("env", "BASE_SHA", "TARGET_SHA", "BUILD_ID"),
        ):
            with self.subTest(policy=policy):
                self.env.update({base:self.base, target:self.target, build:"job-123"})
                data = self.call(ci=policy)
                self.assertEqual((data["base"], data["target"], data["build"]), (self.base, self.target, "job-123"))
                self.assertEqual(data["sha256"], hashlib.sha256(XML).hexdigest())
                self.output.unlink()
        self.file.write_bytes(b"package shop;\nclass Order {}\n")
        new_head = self.commit()
        self.env.update(BASE_SHA=self.target, TARGET_SHA=new_head, BUILD_ID="job-124")
        data = self.call(ci="env")
        self.assertEqual((data["base"], data["target"], data["build"]), (self.target, new_head, "job-124"))

    def test_ci_rejects_missing_or_ambiguous_evidence(self):
        self.env.update(TARGET_SHA=self.target, BUILD_ID="job-123")
        self.env.pop("BASE_SHA", None)
        self.call(ci="env", valid=False)
        for base in ("0"*40, self.base[:10], "HEAD~1", "secret-argument", self.target):
            self.env["BASE_SHA"] = base
            self.call(ci="env", valid=False)
        self.env.update(BASE_SHA=self.target, TARGET_SHA=self.base)
        self.call(ci="env", valid=False)
        self.env.update(BASE_SHA=self.base, TARGET_SHA=self.target)
        self.call("--target", self.target, ci="env", valid=False)
        self.xml.unlink()
        self.call(ci="env", valid=False)
        self.assertFalse(self.output.exists())
        self.assertFalse(self.call("--failed-collection", ci="env")["collected"])

    def test_real_git_changes_renames_deletes_packages_and_hash(self):
        data = self.call("--jacoco", str(self.xml), "--tests", "5", "--failed", "2",
                         "--exclude", "shop/Order.java")
        self.assertEqual((data["base"],data["target"],data["build"]), (self.base,self.target,"job-42"))
        self.assertEqual(data["sha256"],hashlib.sha256(XML).hexdigest())
        self.assertTrue(data["collected"])
        self.assertEqual((data["tests"],data["failed"]),(5,2))
        self.assertEqual([(c["file"],c["line"]) for c in data["changes"]], [
            ("shop/Order.java",3),("shop/dto/Item.java",1),("shop/dto/Item.java",2),
            ("shop/示例.java",1),("shop/示例.java",2)])
        self.assertEqual(data["exclusions"],{"shop/Order.java":"shop/Order.java","shop/dto/Item.java":"shop/**/dto/**"})
        self.assertNotIn("PRIVATE-SOURCE",str(data))
        self.assertEqual(self.git("status","--porcelain"),"")
        original=self.output.read_bytes()
        self.call(valid=False)
        self.assertEqual(original,self.output.read_bytes())

    def test_legacy_head_default_and_surefire(self):
        reports = self.repo / "orders/target/surefire-reports"
        reports.mkdir()
        (reports / "TEST-job.xml").write_bytes(b'<testsuite tests="7" failures="1" errors="2"/>')
        data = self.call(legacy=True)
        self.assertEqual((data["base"],data["target"]),(self.base,self.target))
        self.assertEqual((data["tests"],data["failed"]),(7,3))
        self.assertEqual(data["exclusions"],{"shop/dto/Item.java":"shop/**/dto/**"})

    def test_reject_wrong_or_short_commit_and_dirty_checkout(self):
        for args in (("--target",self.base,"--base",self.target),("--base",self.base[:10]),
                     ("--target","HEAD"),("--base",self.target),("--module","../project/orders"),
                     ("--build","http://secret-argument"),("--tests","1","--failed","2"),("--tests","1")):
            self.call(*args,valid=False)
        dirty=self.repo / "untracked.txt"
        dirty.write_bytes(b"PRIVATE-SOURCE")
        self.call(valid=False)
        dirty.unlink()
        self.file.write_bytes(b"PRIVATE-SOURCE")
        self.call(valid=False)
        self.git("add","--all")
        self.call(valid=False)
        self.assertFalse(self.output.exists())

    def test_unmappable_or_oversized_source_rejected(self):
        for content in (b"package other;\nclass Order {}",b"package shop;\x00",
                        b"package shop;\n"+b"// x\n"*5001):
            self.file.write_bytes(content)
            self.target=self.commit()
            self.call(valid=False)
        self.assertFalse(self.output.exists())

    def test_ambiguous_or_oversized_report(self):
        for xml in (XML.replace(SOURCE.encode(),SOURCE.encode()*2),
                    XML.replace(b"</sourcefile>",b'<line nr="2" mi="0" ci="1" mb="0" cb="0"/></sourcefile>'),
                    b"\xff", b"<report>",
                    b" " * 10_000_001, b'<!DOCTYPE report [<!ENTITY v "value">]><report/>'):
            self.xml.write_bytes(xml)
            self.call(valid=False)
        self.assertFalse(self.output.exists())

    def test_failed_missing_and_no_session(self):
        self.xml.write_bytes(XML.replace(SESSION.encode(),b""))
        self.assertFalse(self.call()["collected"])
        self.output.unlink()
        self.xml.unlink()
        self.call(valid=False)
        missing=self.call(legacy=True)
        self.assertNotIn("sha256",missing)
        self.assertTrue(missing["collected"])
        self.output.unlink()
        self.assertFalse(self.call("--failed-collection",legacy=True)["collected"])

    def test_manifest_byte_limit(self):
        # Two subdirectories keep each name within the usual 255-byte component limit.
        package = "示" * 65
        folder = self.src / package / package
        folder.mkdir(parents=True)
        text = f"package shop.{package}.{package};\n" + "// x\n" * 4900
        (folder / "Large.java").write_bytes(text.encode())
        self.target = self.commit()
        self.call(valid=False)
        self.assertFalse(self.output.exists())

    def test_sha256_repository_rejects_abbreviated_baseline(self):
        self.repo = self.root / "sha256"
        self.repo.mkdir()
        self.git("init", "--quiet", "--object-format=sha256")
        self.src = self.repo / "orders/src/main/java/shop"
        self.src.mkdir(parents=True)
        self.file = self.src / "Order.java"
        self.file.write_bytes(b"package shop;\nclass Order {}\n")
        self.base = self.commit()
        self.file.write_bytes(b"package shop;\nclass Order { int count; }\n")
        self.target = self.commit()
        self.assertEqual(len(self.target),64)
        self.call("--jacoco",str(self.xml),"--base",self.base[:40],valid=False)
        self.assertEqual(self.call("--jacoco",str(self.xml))["base"],self.base)

    def test_java_lines_that_resemble_git_headers(self):
        self.file.write_bytes(b"package shop;\nclass Order {\n/*\n+++ b/private.java\n@@\n*/\nint b;\n}\n")
        self.target=self.commit()
        lines=[r["line"] for r in self.call()["changes"] if r["file"]=="shop/Order.java"]
        self.assertEqual(lines,[3,4,5,6])


if __name__ == "__main__":
    unittest.main()
