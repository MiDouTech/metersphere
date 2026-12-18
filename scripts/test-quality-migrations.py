"""Run the quality migration suite in a fresh loopback-only MySQL 8 instance on Windows."""
import os
from pathlib import Path
import secrets
import socket
import subprocess
import sys
import tempfile
import time

root = Path(__file__).resolve().parents[1]
binary = Path(os.getenv("MYSQL_BIN", "C:/Program Files/MySQL/MySQL Server 8.0/bin"))
flags = subprocess.CREATE_NO_WINDOW
all_mysql = "--all-mysql" in sys.argv
with tempfile.TemporaryDirectory(prefix="ms-status-") as directory:
    folder = Path(directory)
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 13326 if all_mysql else 0))
        port = str(listener.getsockname()[1])
    # Older opt-in tests hardcode this loopback fixture. Never use a running instance.
    password = "quality-test-only" if all_mysql else secrets.token_hex(24)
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
        verified = False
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
            mysql = [str(binary / "mysql.exe"), *admin[1:], "--batch", "--skip-column-names", "--raw", "status_verify"]
            identity = subprocess.check_output(mysql + ["-e", "SELECT @@datadir,@@server_uuid"], env=env)
            location, uuid = identity.decode().strip().split("\t")
            if server.poll() is not None or Path(location).resolve() != (folder / "data").resolve():
                raise RuntimeError("Test database identity mismatch")
            verified = True
            def execute(sql, valid=True):
                proc = subprocess.run(mysql, input=sql, capture_output=True, creationflags=flags, env=env)
                if (proc.returncode == 0) != valid:
                    raise AssertionError("Unexpected SQL outcome for isolated verification")
                if not valid and b"1062" not in proc.stderr:
                    raise AssertionError("Expected a uniqueness violation")
                return proc.stdout.strip()

            migrations = root / "backend/framework/domain/src/main/resources/migration/3.7.2/ddl"
            for version in range(188, 196):
                path, = migrations.glob(f"V3.7.2_{version}__*.sql")
                execute(path.read_bytes())
            insert = b"""INSERT INTO ai_personal_handoff
                (ref_id,project_id,owner_id,task_id,task_version,request_id,expires_at,state,changed_at)
                VALUES ('ref1','p','owner','task',1,'request',1000,'ISSUED',10);"""
            execute(insert)
            execute(insert.replace(b"ref1", b"ref2"), False)
            execute(insert.replace(b"ref1", b"ref3").replace(b"'owner'", b"'second'"))
            report = b"""INSERT INTO agent_whitebox_report(project_id,request_id,actor_id,fingerprint,build_id,created_at,report_json)
                VALUES('p','r','owner',REPEAT('a',64),'build',1,'{}');"""
            execute(report)
            execute(report, False)
            execute(report.replace(b"'p'", b"'other'"))
            for table in [b'ai_personal_handoff',b'agent_whitebox_report']:
                if execute(b"SELECT COUNT(*) FROM " + table) != b"2":
                    raise AssertionError("Unexpected persisted record count")
            for table in [b'ai_mini_assistance', b'agent_business_reservation', b'agent_business_reservation_event']:
                if execute(b"SELECT COUNT(*) FROM " + table) != b"0":
                    raise AssertionError("Unexpected non-empty migration")
            binding = b"""INSERT INTO functional_case_data_requirement
                VALUES('org','p','c',1,'asset','v',1,'job',1,1,'owner',1);"""
            execute(binding)
            execute(binding, False)
            execute(binding.replace(b"'job'", b"'job2'"), False)
            execute(binding.replace(b"'job'", b"'job3'").replace(b"'c',1", b"'c',2"))
            snapshot = b"""INSERT INTO agent_quality_plan_snapshot VALUES('p','plan','u','request1',1,'[]')
                ON DUPLICATE KEY UPDATE captured_at=captured_at;"""
            execute(snapshot)
            execute(snapshot.replace(b",1,", b",2,"))
            if execute(b"SELECT captured_at FROM agent_quality_plan_snapshot") != b"1":
                raise AssertionError("Retry changed snapshot")
            receipt = b"""INSERT INTO agent_quality_evidence_writeback
                (project_id,actor_id,request_id,operation_id,fingerprint,plan_id,relation_id,case_id,
                 source_revision,expectation,execution_result,missing_count,extra_count,duplicate_rows,created_at)
                VALUES ('p','owner','req','op',REPEAT('a',64),'plan','link','case',REPEAT('b',64),
                        'EQUAL','ERROR',1,0,0,100);"""
            execute(receipt)
            execute(receipt.replace(b"'op'", b"'other'"), False)
            execute(receipt.replace(b"'owner'", b"'other'"))
            execute(receipt.replace(b"'p'", b"'other'"))
            execute(receipt.replace(b"'req'", b"'REQ'"))
            if execute(b"SELECT COUNT(*) FROM agent_quality_evidence_writeback") != b"4":
                raise AssertionError("Receipt key scope or case sensitivity changed")
            # Old hand reservations omit the three fields. New plan claims require the entire tuple.
            held = b"""INSERT INTO agent_business_reservation
                (id,organization_id,project_id,actor_id,asset_id,version_id,record_key,system_ref,
                 environment_ref,merchant_ref,object_type,instance_hash,state,revision,created_at,expires_at)
                 VALUES('one','org','p','owner','a','v','key','sys','env','merchant','order',
                        REPEAT('a',64),'RELEASED',1,1,2);"""
            execute(held)
            incomplete = subprocess.run(mysql, input=b"UPDATE agent_business_reservation SET plan_id='plan'",
                                        capture_output=True, creationflags=flags, env=env)
            if incomplete.returncode == 0 or b"3819" not in incomplete.stderr:
                raise AssertionError("Partial reservation source was not rejected")
            execute(b"UPDATE agent_business_reservation SET plan_id='plan',case_id='c',case_revision=2")
            print("PASS isolated MySQL: migrations 188-195, handoff, whitebox, revision, receipt and reservation checks")
            if all_mysql:
                execute(b"CREATE DATABASE quality_verify CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci")
                config = folder / "connection.properties"
                config.write_text(f"url=jdbc:mysql://127.0.0.1:{port}/?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC\n"
                                  f"user=root\npassword={password}\nisolated=true\nserverUuid={uuid}\n", encoding="ascii")
                services = root / "backend/services"
                tests = sorted(f.stem for f in services.glob("*/src/test/**/*Test*.java")
                               if "quality.mysql" in f.read_text(encoding="utf8"))
                if not tests:
                    raise RuntimeError("No opt-in quality tests found")
                subprocess.run([str(root / "mvnw.cmd"), "-o", "-pl", "backend/services/agent-integration",
                                "-am", "test", "-Dmaven.compiler.useIncrementalCompilation=false",
                                "-Dmaven.antrun.skip=true", "-Dsurefire.failIfNoSpecifiedTests=false",
                                "-Dquality.mysql=true", "-Dquality.mysql.datadir=" + str(folder / "data"),
                                "-Dplan.review.mysql.config=" + str(config), "-Dplan.review.repo.root=" + str(root),
                                "-Dtest=" + ",".join(tests)], cwd=root, check=True,
                               env=dict(os.environ, MS_QUALITY_TEST_PORT=port, MS_QUALITY_TEST_PASSWORD=password))
            elif "--integration" in sys.argv:
                subprocess.run([str(root / "mvnw.cmd"), "-o", "-pl", "backend/services/agent-integration",
                                "-am", "test", "-Dmaven.compiler.useIncrementalCompilation=false",
                                "-Dmaven.antrun.skip=true", "-Dsurefire.failIfNoSpecifiedTests=false",
                                "-Dquality.mysql=true", "-Dtest=AgentCaseImportMySqlTests,QualityPlanTests"],
                               cwd=root, check=True, env=dict(os.environ, MS_QUALITY_TEST_PORT=port,
                                                              MS_QUALITY_TEST_PASSWORD=password))
        finally:
            if server.poll() is None:
                if verified:
                    subprocess.run(admin + ["shutdown"], env=env, **options)
                else:
                    server.terminate()
                # Windows can retain the InnoDB log handle after reporting shutdown.
                server.wait(timeout=240)
