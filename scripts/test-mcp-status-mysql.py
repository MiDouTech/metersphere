"""Run the MCP adjustment suite in a fresh loopback-only MySQL 8 instance on Windows."""
import os
from pathlib import Path
import secrets
import socket
import subprocess
import tempfile
import time

root = Path(__file__).resolve().parents[1]
binary = Path(os.getenv("MYSQL_BIN", "C:/Program Files/MySQL/MySQL Server 8.0/bin"))
flags = subprocess.CREATE_NO_WINDOW
tests = (
    "AgentInspectionTests,AgentStatusTests,AgentStatusMySqlTests,AgentBatchBodyFailureTests,"
    "AgentDirectExecutionTests,AgentFunctionalCaseSearchServiceTests,AgentMcpStreamableServiceTests,"
    "AgentMcpToolRegistryTests,PlanCaseEffectiveViewServiceTests,AgentCaseSchemaMapperTests,"
    "AgentSafeErrorMapperTests,AgentMcpBundleServiceTests,AgentTestPlanWriteServiceTests"
)
with tempfile.TemporaryDirectory(prefix="ms-status-") as directory:
    folder = Path(directory)
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        port = str(listener.getsockname()[1])
    password = secrets.token_hex(24)
    init = folder / "init.sql"
    args = [str(binary / "mysqld.exe"), "--no-defaults", "--datadir=" + str(folder / "data"), "--console"]
    with (folder / "mysql.log").open("wb") as log:
        options = dict(stdout=log, stderr=log, creationflags=flags)
        subprocess.run(args + ["--initialize-insecure"], check=True, **options)
        init.write_text("ALTER USER 'root'@'localhost' IDENTIFIED BY '" + password +
                        "';\nCREATE DATABASE status_verify CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;\n",
                        encoding="ascii")
        server = subprocess.Popen(args + ["--port=" + port, "--bind-address=127.0.0.1",
                                          "--mysqlx=OFF", "--init-file=" + str(init)], **options)
        admin = [str(binary / "mysqladmin.exe"), "--no-defaults", "--protocol=TCP",
                 "--host=127.0.0.1", "--port=" + port, "--user=root"]
        env = dict(os.environ, MYSQL_PWD=password)
        try:
            for _ in range(60):
                if server.poll() is not None:
                    raise RuntimeError("Isolated MySQL stopped before startup")
                if subprocess.run(admin + ["ping"], env=env, **options).returncode == 0:
                    break
                time.sleep(1)
            else:
                raise TimeoutError("Isolated MySQL did not become ready")
            init.unlink()
            subprocess.run([str(root / "mvnw.cmd"), "-o", "-pl", "backend/services/agent-integration",
                            "-am", "test", "-Dtest=" + tests, "-Dstatus.mysql=true",
                            "-Dsurefire.failIfNoSpecifiedTests=false"], cwd=root, check=True,
                           env=dict(os.environ, MS_STATUS_TEST_PASSWORD=password, MS_STATUS_TEST_PORT=port))
        finally:
            if server.poll() is None:
                subprocess.run(admin + ["shutdown"], env=env, **options)
                server.wait(timeout=60)
