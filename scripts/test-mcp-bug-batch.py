import pathlib,subprocess,os
root=pathlib.Path.cwd(); out=root/'.build/bug-batch';out.mkdir(exist_ok=True)
repo=pathlib.Path.home()/'.m2/repository'; jars=[p for p in repo.rglob('*.jar') if not p.name.endswith(('-sources.jar','-javadoc.jar'))]
# Prefer the most recent cached version of each artifact.
selected={}
for p in sorted(jars): selected[str(p.parent.parent)]=p
cp=os.pathsep.join([str(out)]+[str(p) for p in root.glob('backend/**/target/classes')]+[str(p) for p in selected.values()])
files=[root/'backend/services/agent-integration/src/main/java/io/metersphere/agent'/p for p in ['dto/AgentBugDTO.java','dto/AgentBugUpdateRequest.java','service/AgentBugWriteService.java','service/AgentGenericMcpWriteService.java','service/AgentMcpStreamableService.java','tool/BuiltinAgentMcpToolConfig.java']]
files.append(root/'backend/services/agent-integration/src/test/java/io/metersphere/agent/service/AgentBugBatchUpdateTests.java')
runner=out/'RunTests.java';runner.write_text('import org.junit.platform.launcher.core.*; import org.junit.platform.launcher.listeners.*; import static org.junit.platform.engine.discovery.DiscoverySelectors.*; public class RunTests { public static void main(String[] a) { var l=new SummaryGeneratingListener(); LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request().selectors(selectClass("io.metersphere.agent.service.AgentBugBatchUpdateTests"),selectClass("io.metersphere.agent.service.AgentBugBatchMySqlTests")).build(),l); l.getSummary().printTo(new java.io.PrintWriter(System.out)); l.getSummary().printFailuresTo(new java.io.PrintWriter(System.out)); if(l.getSummary().getTestsFailedCount()>0 || l.getSummary().getTestsSucceededCount()<9 || l.getSummary().getTestsSkippedCount()>0)System.exit(1); }}')
files.append(root/'backend/services/agent-integration/src/test/java/io/metersphere/agent/service/AgentBugBatchMySqlTests.java')
files.append(runner)
args=out/'javac.args';args.write_text('-encoding UTF-8 -cp "'+cp.replace('\\','/')+'" -d "'+str(out).replace('\\','/')+'" '+' '.join('"'+str(p).replace('\\','/')+'"' for p in files))
subprocess.run(['javac','@'+str(args)],check=True)
args=out/'java.args';args.write_text('-Dquality.mysql=true -cp "'+cp.replace('\\','/')+'" RunTests')
subprocess.run(['java','@'+str(args)],check=True)
