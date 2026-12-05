import subprocess,time,uuid,socket
from pathlib import Path
root=Path.cwd(); run=root/".build"/("bug-batch-mysql-"+uuid.uuid4().hex[:8]);run.mkdir();data=run/"data";data.mkdir()
bin=Path(r"C:/Program Files/MySQL/MySQL Server 8.0/bin");flags=subprocess.CREATE_NO_WINDOW
with socket.socket() as s:s.bind(("127.0.0.1",13326))
with (run/"mysql.log").open("wb") as log:
 subprocess.run([str(bin/"mysqld.exe"),"--no-defaults","--initialize-insecure","--datadir="+str(data),"--console"],stdout=log,stderr=log,check=True,creationflags=flags)
 server=subprocess.Popen([str(bin/"mysqld.exe"),"--no-defaults","--datadir="+str(data),"--port=13326","--bind-address=127.0.0.1","--mysqlx=OFF","--console"],stdout=log,stderr=log,creationflags=flags)
 try:
  for _ in range(120):
   if b"ready for connections" in (run/"mysql.log").read_bytes():break
   time.sleep(.5)
  subprocess.run([str(bin/"mysql.exe"),"--no-defaults","-h127.0.0.1","-P13326","-uroot"],input=b"CREATE DATABASE quality_verify; ALTER USER 'root'@'localhost' IDENTIFIED BY 'quality-test-only';",stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,check=True,creationflags=flags)
  result=subprocess.run(["python","scripts/test-mcp-bug-batch.py"],creationflags=flags,stdout=subprocess.PIPE,stderr=subprocess.STDOUT)
  (root/".build/bug-batch/results.log").write_bytes(result.stdout)
  print(result.stdout.decode("utf-8",errors="replace"),flush=True)
  print("ISOLATED_TEST_EXIT",result.returncode,flush=True)
 finally:
  subprocess.run(["taskkill","/PID",str(server.pid),"/T","/F"],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL);server.wait(timeout=20);print("ISOLATED_MYSQL_STOPPED",flush=True)

raise SystemExit(result.returncode)
