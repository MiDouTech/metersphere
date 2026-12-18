"""Generate local integration inputs for the isolated whitebox browser test, without modifying project Git state."""
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import json

ROOT = Path(__file__).resolve().parents[1]


def generate():
    target = ROOT / ".build"
    target.mkdir(exist_ok=True)
    folder = Path(tempfile.mkdtemp(prefix="whitebox-ci-", dir=target))
    env = {k: v for k, v in os.environ.items() if not k.upper().startswith("GIT_")}
    env.update(GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=os.devnull, MAVEN_OPTS="-Xmx320m")
    def run(*args):
        return subprocess.check_output(args, cwd=folder, env=env, stderr=subprocess.STDOUT).decode().strip()

    run("git", "init", "-q")
    (folder / ".gitignore").write_text("target/\n")
    (folder / "pom.xml").write_text("""<project xmlns="http://maven.apache.org/POM/4.0.0">
      <modelVersion>4.0.0</modelVersion><groupId>sample</groupId><artifactId>quality-check</artifactId><version>1</version>
      <properties><maven.compiler.release>21</maven.compiler.release></properties>
      <dependencies><dependency><groupId>org.junit.jupiter</groupId><artifactId>junit-jupiter</artifactId>
      <version>5.12.2</version><scope>test</scope></dependency></dependencies>
      <build><plugins>
      <plugin><artifactId>maven-resources-plugin</artifactId><version>3.3.1</version></plugin>
      <plugin><artifactId>maven-compiler-plugin</artifactId><version>3.14.1</version></plugin>
      <plugin><artifactId>maven-surefire-plugin</artifactId><version>3.5.4</version></plugin>
      <plugin><groupId>org.jacoco</groupId><artifactId>jacoco-maven-plugin</artifactId><version>0.8.12</version>
      <executions><execution><goals><goal>prepare-agent</goal></goals></execution></executions></plugin>
      </plugins></build></project>""")
    java = folder / "src/main/java/sample/Order.java"
    test = folder / "src/test/java/sample/OrderTest.java"
    for f in (java, test):
        f.parent.mkdir(parents=True)
    test.write_text("""package sample;
class OrderTest {
    @org.junit.jupiter.api.Test void positive() {
        org.junit.jupiter.api.Assertions.assertTrue(Order.valid(1));
    }
}
""")
    revisions = []
    for rule in ("true", "quantity > 0"):
        java.write_text("""package sample;
class Order {
    static boolean valid(int quantity) {
        return %s;
    }
}
""" % rule)
        run("git", "add", ".gitignore", "pom.xml", "src")
        run("git", "-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid",
            "commit", "-qm", "Local sample " + str(len(revisions)))
        revisions.append(run("git", "rev-parse", "HEAD"))
    wrapper = ROOT / ("mvnw.cmd" if os.name == "nt" else "mvnw")
    run(str(wrapper), "-o", "test", "org.jacoco:jacoco-maven-plugin:0.8.12:report")
    manifest = folder / "target/manifest.json"
    run(sys.executable, str(ROOT / "backend/services/agent-integration/WhiteboxManifest.py"),
        "--base", revisions[0], "--target", revisions[1], "--build", folder.name, "--output", str(manifest))
    result = json.loads(manifest.read_bytes())
    if (not result["collected"] or result["changes"] != [{"file": "sample/Order.java", "line": 4}]
            or result.get("tests") != 1 or result.get("failed") != 0):
        raise ValueError("Unexpected report or test count")
    print(folder)


if __name__ == "__main__":
    try:
        generate()
    except subprocess.CalledProcessError as exc:
        sys.exit(f"Local fixture failed at {Path(exc.cmd[0]).name} (exit {exc.returncode}).")
