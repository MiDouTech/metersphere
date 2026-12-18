"""Build a local Q09 manifest for one Java module in a clean CI checkout after Maven verify.

python backend/services/agent-integration/WhiteboxManifest.py \\
  --module backend/services/agent-integration --base HEAD~1 --build ci-123 \\
  --output whitebox.json

Pair the JSON with target/site/jacoco/jacoco.xml from that same isolated build.
Pass --failed-collection for a known failed collector. Never reuse target directories.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
from functools import lru_cache
from fnmatch import fnmatchcase
import xml.etree.ElementTree as ET
import re
import subprocess
import sys
import threading
import unicodedata
from xml.parsers import expat


MAX_XML = 10_000_000
MAX_JSON = 2_000_000
MAX_SOURCE = 8_000_000
MAX_CHANGES = 5_000
MAX_FILES = 1_000


class Invalid(Exception):
    """All messages are static, suitable for CI logs."""


def check(condition, reason):
    if not condition:
        raise Invalid(reason)


class Parser(argparse.ArgumentParser):
    def error(self, message):
        raise Invalid("Invalid arguments. Use --help for the supported options.")


def git(*args, limit=2_000_000):
    # Read locally only. Do not refresh the index, follow replacements or fetch missing objects.
    env = dict(os.environ, GIT_NO_LAZY_FETCH="1", GIT_TERMINAL_PROMPT="0",
               GIT_OPTIONAL_LOCKS="0", GIT_NO_REPLACE_OBJECTS="1")
    with subprocess.Popen(
        ["git", "--literal-pathspecs", "-c", "core.fsmonitor=false", *args],
        stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, env=env
    ) as proc:
        timeout = threading.Timer(30, proc.kill)
        timeout.start()
        try:
            data = proc.stdout.read(limit + 1)
            if len(data) > limit:
                proc.kill()
                raise Invalid("Git output is too large.")
            check(proc.wait() == 0, "Git failed. Check repository, local commits and paths.")
            return data
        finally:
            timeout.cancel()


def clean(target):
    check(git("rev-parse", "--verify", "HEAD").strip() == target.encode(),
          "Target must be the checked-out HEAD.")
    check(not git("status", "--porcelain=v1", "-z", "--untracked-files=all", "--ignore-submodules=none"),
          "A clean checkout is required, including untracked files.")


def source_root(module):
    path = Path(module)
    check(not path.is_absolute() and not path.drive and ".." not in path.parts
          and all(re.fullmatch(r"[\w. -]+", part) for part in path.parts),
          "Use one repository-relative module directory.")
    root = path / "src/main/java"
    check(root.resolve() == Path.cwd() / root and root.is_dir(),
          "Expected an unambiguous module containing src/main/java.")
    return root.as_posix()


def valid_path(path):
    if not path.endswith(".java") or len(path.encode("utf-16-le")) > 600:
        return False
    return all(part and all(c.isalpha() or c in "0123456789_$-" for c in part)
               for part in path[:-5].split("/"))


def utf8(data):
    return data.decode("utf-8", errors="strict")


def source(blob):
    size = int(git("cat-file", "-s", blob))
    check(size <= MAX_SOURCE, "Java source exceeds the size limit.")
    data = git("cat-file", "blob", blob, limit=MAX_SOURCE)
    check(b"\x00" not in data and b"\r" not in data.replace(b"\r\n", b""),
          "Binary or ambiguous Java line endings.")
    return utf8(data)


def package_matches(path, text):
    # JaCoCo uses package plus SourceFile. Do not silently map a misplaced compilation unit.
    prefix = re.sub(r"(?s:/\*.*?\*/)|//[^\n]*", " ", text.lstrip("\ufeff"))
    match = re.search(r"(?m)^\s*package\s+([\w$]+(?:\s*\.\s*[\w$]+)*)\s*;", prefix)
    package = re.sub(r"\s+", "", match[1]).replace(".", "/") if match else ""
    check(package == path.rpartition("/")[0], "Java package and source path disagree.")


def hunk_lines(patch):
    # Only parse zero-context hunk headers. A source line, even one starting +++ or @@,
    # is always prefixed with its own diff marker. Split on LF only, as Git does.
    header = re.compile(rb"^@@ -\d+(?:,\d+)? \+(\d+)(?:,(\d+))? @@(?: .*)?$")
    found = False
    for line in patch.split(b"\n"):
        if line.startswith(b"@@"):
            match = header.fullmatch(line)
            check(match, "Unsupported Git hunk.")
            found = True
            start, count = int(match[1]), int(match[2] or b"1")
            yield from range(start, start + count)
    check(found, "No textual diff for a changed Java file.")


def changes(base, target, root):
    tree = git("ls-tree", "-r", "-z", "--name-only", target, "--", root)
    files = {}
    prefix = root + "/"
    for raw in tree.split(b"\x00"):
        if not raw.endswith(b".java"):
            continue
        path = utf8(raw).removeprefix(prefix)
        key = unicodedata.normalize("NFC", path).casefold()
        check(key not in files, "Ambiguous Java path in module.")
        files[key] = path
    check(files, "No tracked Java source in the selected module.")
    # NUL-delimited names keep filenames independent of diff bodies and Git quoting.
    raw = git("diff", "--raw", "-z", "--no-abbrev", "--no-ext-diff", "--no-textconv",
              "--find-renames=50%", base, target, "--", root)
    entries = iter(raw.split(b"\x00"))
    output = []
    seen = set()
    total_bytes = 0
    for meta in entries:
        if not meta:
            break
        old_mode, new_mode, old, new, status = meta.decode("ascii").split()
        path = next(entries)
        if status.startswith("R"):
            path = next(entries)
        if status == "D" or not path.endswith(b".java"):
            continue
        check(path.startswith(prefix.encode()) and new_mode in ("100644", "100755")
              and (status == "A" or status == "M" or status.startswith("R")),
              "Unsupported Java path, mode or change type.")
        name = utf8(path[len(prefix.encode()):])
        check(valid_path(name) and name not in seen, "Invalid or duplicate Java source path.")
        seen.add(name)
        check(len(seen) <= MAX_FILES, "Too many changed Java files.")
        if old == new:
            continue
        text = source(new)
        total_bytes += len(text.encode())
        check(total_bytes <= 32_000_000, "Total changed Java source is too large.")
        package_matches(name, text)
        length = text.count("\n") + int(bool(text) and not text.endswith("\n"))
        if status == "A":
            lines = range(1, length + 1)
        else:
            check(old_mode in (":100644", ":100755"), "Unsupported original file type.")
            total_bytes += len(source(old).encode())
            check(total_bytes <= 32_000_000, "Total changed Java source is too large.")
            patch = git("diff", "--no-color", "--no-textconv", "--no-ext-diff",
                        "--diff-algorithm=myers", "--no-indent-heuristic", "--inter-hunk-context=0",
                        "--unified=0", old, new, limit=16_000_000)
            lines = hunk_lines(patch)
        last = 0
        for line in lines:
            check(last < line <= length, "Ambiguous target line mapping.")
            check(len(output) < MAX_CHANGES, "More than 5000 changed lines.")
            output.append({"file": name, "line": line})
            last = line
    return sorted(output, key=lambda item: (item["file"], item["line"]))


def local_xml(path, limit):
    check(path.is_file() and not path.is_symlink(), "Expected regular XML input.")
    with path.open("rb") as stream:
        data = stream.read(limit + 1)
    check(len(data) <= limit and b"\x00" not in data and b"<!DOCTYPE" not in data,
          "Invalid or oversized Maven XML input.")
    return ET.fromstring(utf8(data)), len(data)


def pom_rules():
    if not Path("pom.xml").exists():
        return []
    pom, _ = local_xml(Path("pom.xml"), 2_000_000)
    return [
        (node.text or "").strip()
        for plugin in pom.findall(".//{*}plugin")
        if plugin.findtext("{*}artifactId") == "jacoco-maven-plugin"
        for node in plugin.findall("{*}configuration/{*}excludes/{*}exclude")
    ]


def test_counts(module):
    reports = module / "target/surefire-reports"
    check(reports.resolve() == Path.cwd() / reports, "Invalid test report directory.")
    remaining = 20_000_000
    totals = {"tests": 0, "failed": 0}
    count = 0
    for path in reports.glob("TEST-*.xml"):
        count += 1
        check(count <= 5000, "Too many test reports.")
        suite, size = local_xml(path, remaining)
        remaining -= size
        check(suite.tag == "testsuite" and all(re.fullmatch("[0-9]{1,10}", suite.get(k, ""))
              for k in ("tests", "failures", "errors")), "Invalid test report counts.")
        tests = int(suite.get("tests"))
        failed = int(suite.get("failures")) + int(suite.get("errors"))
        check(failed <= tests, "Test failures exceed test count.")
        totals["tests"] += tests
        totals["failed"] += failed
    check(totals["tests"] <= 2147483647, "Test totals exceed integer limit.")
    return totals if count else {}


def matches(path, rule):
    parts, pattern = path.split("/"), rule.split("/")

    @lru_cache(maxsize=None)
    def visit(i, j):
        if j == len(pattern):
            return i == len(parts)
        if pattern[j] == "**":
            return visit(i, j + 1) or (i < len(parts) and visit(i + 1, j))
        return i < len(parts) and fnmatchcase(parts[i], pattern[j]) and visit(i + 1, j + 1)

    return visit(0, 0)


def exclusions(items, rules):
    check(len(rules) <= 1000, "Too many exclusion rules.")
    paths = sorted({item["file"] for item in items})
    result = {}
    for rule in rules:
        check(0 < len(rule.encode("utf-16-le")) <= 400 and not rule.startswith("/")
              and all(c.isalpha() or c in "0123456789_$*/. -" for c in rule)
              and all(part not in ("", ".", "..") for part in rule.split("/")),
              "Invalid exclusion rule.")
        for path in paths:
            target = path if rule.endswith(".java") else path[:-5] + ".class"
            if path not in result and matches(target, rule):
                result[path] = rule
    return result


def report(path, items):
    check(path.is_file() and not path.is_symlink(), "Use a regular JaCoCo XML file.")
    with path.open("rb") as stream:
        raw = stream.read(MAX_XML + 1)
    check(0 < len(raw) <= MAX_XML, "JaCoCo XML must be 1 to 10000000 bytes.")
    text = utf8(raw)
    check(not text.startswith("\ufeff") and "\x00" not in text, "Use UTF-8 XML without BOM.")
    parser = expat.ParserCreate()
    wanted = {item["file"] for item in items}
    seen = set()
    stack = []
    package = ""
    session = executable = False
    source_lines = set()
    changed_source = False

    def doctype(name, system, public, internal):
        check(name == "report" and system == "report.dtd" and not internal,
              "Unsupported XML document type.")

    def start(tag, attrs):
        nonlocal session, executable, package, changed_source
        parent = stack[-1] if stack else None
        check((parent is not None or tag == "report") and len(stack) < 40, "Invalid JaCoCo structure.")
        if tag == "sessioninfo":
            check(parent == "report" and "id" in attrs and all(
                re.fullmatch("[0-9]{1,19}", attrs.get(k, "")) for k in ("start","dump")),
                "Invalid JaCoCo session.")
            session = True
        elif tag == "package":
            check(parent in ("report", "group") and "name" in attrs, "Invalid JaCoCo package.")
            package = attrs["name"]
        elif tag == "sourcefile":
            check(parent == "package" and "name" in attrs, "Invalid JaCoCo source.")
            name = (package + "/" if package else "") + attrs["name"]
            changed_source = name in wanted
            source_lines.clear()
            if changed_source:
                check(name not in seen, "Multiple report entries match the same changed source.")
                seen.add(name)
        elif tag == "line":
            check(parent == "sourcefile" and all(
                re.fullmatch("[0-9]{1,9}", attrs.get(k, "")) for k in ("nr","mi","ci","mb","cb")),
                "Invalid JaCoCo line.")
            check(int(attrs["nr"]) > 0 and int(attrs["mi"]) + int(attrs["ci"]) > 0
                  and (int(attrs["cb"]) == 0 or int(attrs["ci"]) > 0), "Invalid JaCoCo counts.")
            if changed_source:
                nr = int(attrs["nr"])
                check(nr not in source_lines, "Duplicate JaCoCo line number.")
                source_lines.add(nr)
            executable = True
        stack.append(tag)

    parser.StartDoctypeDeclHandler = doctype
    parser.StartElementHandler = start
    parser.EndElementHandler = lambda _: stack.pop()
    parser.SetParamEntityParsing(expat.XML_PARAM_ENTITY_PARSING_NEVER)
    parser.Parse(text, True)
    return hashlib.sha256(raw).hexdigest(), session and executable


CI_FIELDS = {
    "env": ("BASE_SHA", "TARGET_SHA", "BUILD_ID"),
    "gitlab-push": ("CI_COMMIT_BEFORE_SHA", "CI_COMMIT_SHA", "CI_JOB_ID"),
    "gitlab-mr": ("CI_MERGE_REQUEST_DIFF_BASE_SHA", "CI_COMMIT_SHA", "CI_JOB_ID"),
    "jenkins": ("GIT_PREVIOUS_SUCCESSFUL_COMMIT", "GIT_COMMIT", "BUILD_TAG"),
}


def resolve_inputs(args):
    # The CI template chooses the comparison policy. Never guess from HEAD~1.
    if args.ci:
        check(args.base is None and args.target is None and args.build is None,
              "Do not mix --ci with --base, --target or --build.")
        fields = CI_FIELDS[args.ci]
        for field in fields:
            check(os.environ.get(field), "Missing CI variable: " + field)
        args.base, args.target, args.build = (os.environ[field] for field in fields)
        check(args.base.strip("0") and args.target.strip("0"), "CI provided a zero commit ID.")
    else:
        check(args.base and args.build, "Provide --ci or both --base and --build.")


def main():
    parser = Parser(description=__doc__, allow_abbrev=False)
    parser.add_argument("--ci", choices=CI_FIELDS, help="Use the selected CI comparison policy.")
    parser.add_argument("--output", required=True)
    parser.add_argument("--base")
    parser.add_argument("--build")
    parser.add_argument("--module", default=".")
    parser.add_argument("--target")
    parser.add_argument("--jacoco")
    parser.add_argument("--failed-collection", action="store_true")
    parser.add_argument("--exclude", action="append", default=[])
    parser.add_argument("--tests", type=int)
    parser.add_argument("--failed", type=int)
    args = parser.parse_args()
    resolve_inputs(args)
    check(git("rev-parse", "--show-prefix").strip() == b"", "Run from repository root.")
    legacy = args.target is None
    if legacy:
        args.target = git("rev-parse", "--verify", "HEAD").decode("ascii").strip()
        # Legacy invocation permits HEAD~N, but never an ambiguous short object ID.
        if re.fullmatch(r"HEAD~[1-9][0-9]{0,6}", args.base):
            args.base = git("rev-parse", "--verify", args.base).decode("ascii").strip()
    for commit in (args.base, args.target):
        check(re.fullmatch(r"(?:[0-9a-f]{40}|[0-9a-f]{64})", commit)
              and git("cat-file", "-t", commit).strip() == b"commit",
              "Use full lowercase Git commit IDs.")
    check(len(args.base) == len(args.target) and args.base != args.target,
          "Use different full commit IDs from the same repository.")
    check(re.fullmatch(r"[A-Za-z0-9_.:-]{1,100}", args.build), "Invalid build ID.")
    check((args.tests is None and args.failed is None) or
          (args.tests is not None and args.failed is not None and 0 <= args.failed <= args.tests <= 2147483647),
          "Provide paired nonnegative test counts with failed <= tests.")
    clean(args.target)
    items = changes(args.base, args.target, source_root(args.module))
    module = Path(args.module)
    xml = Path(args.jacoco) if args.jacoco else module / "target/site/jacoco/jacoco.xml"
    manifest = dict(base=args.base, target=args.target, build=args.build, collected=not args.failed_collection,
                    changes=items, exclusions=exclusions(items, args.exclude + pom_rules()))
    if not args.jacoco:
        check(xml.resolve() == Path.cwd() / xml, "Use a local module report.")
    if args.jacoco or xml.exists() or (not legacy and not args.failed_collection):
        digest, collected = report(xml, items)
        manifest.update(sha256=digest, collected=collected and not args.failed_collection)
    if args.tests is not None:
        manifest.update(tests=args.tests, failed=args.failed)
    else:
        manifest.update(test_counts(module))
    encoded = json.dumps(manifest, ensure_ascii=False, separators=(",", ":")).encode()
    check(len(encoded) <= MAX_JSON, "Manifest exceeds 2000000 bytes.")
    clean(args.target)
    with Path(args.output).open("xb") as stream:
        stream.write(encoded)


if __name__ == "__main__":
    try:
        main()
    except Invalid as error:
        sys.exit(str(error))
    except (OSError, ValueError, StopIteration, ET.ParseError, expat.ExpatError, subprocess.SubprocessError):
        sys.exit("Unable to generate manifest. Check local input formats, sizes and unused output path.")
