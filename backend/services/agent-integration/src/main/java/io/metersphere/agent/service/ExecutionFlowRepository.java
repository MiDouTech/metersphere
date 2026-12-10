package io.metersphere.agent.service;

import static io.metersphere.agent.service.ExecutionFlowSupport.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ExecutionFlowRepository {
  final JdbcTemplate jdbc;
  public ExecutionFlowRepository(JdbcTemplate jdbc){this.jdbc=jdbc;}
  public JdbcTemplate jdbc(){return jdbc;}
  Map<String,Object> lockRun(String project,String session,boolean write){
    var rows=jdbc.queryForList("SELECT r.phase,r.scope_json FROM agent_run_lifecycle r JOIN external_executor_session s ON s.id=r.session_id WHERE s.id=? AND s.project_id=?"+(write?" FOR UPDATE":""),session,project);
    if(rows.size()!=1)throw AgentBusinessAccess.denied();var row=rows.getFirst();
    if(write&&"TERMINAL".equals(row.get("phase")))throw error("FLOW_TRANSITION_INVALID","运行已结束，执行计划保持只读");return row;
  }
  Map<String,Object> plan(String project,String session,boolean lock){var rows=jdbc.queryForList("SELECT * FROM agent_execution_flow_plan WHERE project_id=? AND session_id=? FOR UPDATE",project,session);return rows.isEmpty()?null:rows.getFirst();}
  Map<String,Object> replay(String project,String actor,String op,Map<String,Object> args){var rows=jdbc.queryForList("SELECT request_hash,result_json FROM agent_execution_flow_receipt WHERE project_id=? AND actor_id=? AND operation=? AND request_id=? FOR UPDATE",project,actor,op,text(args,"requestId",128));if(rows.isEmpty())return null;if(!hash(args).equals(rows.getFirst().get("request_hash")))throw error("FLOW_VERSION_CONFLICT","同一请求编号的内容不同");return read((String)rows.getFirst().get("result_json"));}
  Map<String,Object> receipt(String project,String actor,String op,Map<String,Object> args,Map<String,Object> result){jdbc.update("INSERT INTO agent_execution_flow_receipt(project_id,actor_id,operation,request_id,request_hash,result_json,create_time) VALUES(?,?,?,?,?,?,?)",project,actor,op,text(args,"requestId",128),hash(args),write(result),System.currentTimeMillis());return read(write(result));}
  List<Map<String,Object>> allItems(String id){return jdbc.queryForList("SELECT payload_json FROM agent_execution_flow_item WHERE plan_id=? ORDER BY item_key FOR UPDATE",id).stream().map(r->read((String)r.get("payload_json"))).toList();}
  void revision(Map<String,Object> p,Map<String,Object> args){if(((Number)p.get("revision")).longValue()!=number(args,"expectedRevision"))throw error("FLOW_VERSION_CONFLICT","执行计划已更新，请回读后继续");}
  void advance(String id){jdbc.update("UPDATE agent_execution_flow_plan SET revision=revision+1,update_time=? WHERE id=?",System.currentTimeMillis(),id);}
}
