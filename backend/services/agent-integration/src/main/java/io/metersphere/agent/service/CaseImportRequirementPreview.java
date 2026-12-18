package io.metersphere.agent.service;

import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.context.AnalysisContext;
import com.alibaba.excel.event.AnalysisEventListener;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.sdk.util.JSON;
import java.io.IOException;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/** Optional worksheet declarations are a preview only. No names or aliases are resolved to assets. */
@Service
public class CaseImportRequirementPreview {
    private static final String KEY="dataRequirements";
    private final GlobalAssetAccess access;
    private final JdbcTemplate jdbc;

    private final AgentBusinessAccess permissions;

    public CaseImportRequirementPreview(GlobalAssetAccess access,JdbcTemplate jdbc,AgentBusinessAccess permissions) {
        this.permissions=permissions;
        this.access=access;
        this.jdbc=jdbc;
    }

    record Declaration(int sheet,int row,int position,String assetId,String versionId,int quantity,String issue) {}

    private static class Parser extends AnalysisEventListener<Map<Integer,String>> {
        private final long deadline;
        private final int sheet;
        private final List<Declaration> rows;
        private final Map<String,Integer> columns=new HashMap<>();
        private boolean duplicate;

        Parser(long deadline,int sheet,List<Declaration> rows) {
            this.deadline=deadline;
            this.sheet=sheet;
            this.rows=rows;
        }

        @Override public void invokeHeadMap(Map<Integer,String> head,AnalysisContext context) {
            head.forEach((index,label)->{
                if(label!=null && !label.isBlank() && columns.putIfAbsent(label.strip(),index)!=null) duplicate=true;
            });
        }

        private String get(Map<Integer,String> row,String column) {
            return Objects.toString(row.get(columns.getOrDefault(column,-1)),"").strip();
        }

        private static int number(String text) {
            return text.matches("[1-9][0-9]{0,4}")?Integer.parseInt(text):0;
        }

        private static String id(String text) {
            return text.matches("[a-zA-Z0-9_-]{1,64}")?text:"";
        }

        @Override public void invoke(Map<Integer,String> row,AnalysisContext context) {
            if(System.nanoTime()>deadline || rows.size()>=500)throw new MSException("IMPORT_PARSE_LIMIT");
            int position=number(get(row,"用例序号"));
            int quantity=number(get(row,"数量"));
            String asset=id(get(row,"数据集ID")),version=id(get(row,"数据版本ID"));
            String issue="";
            if(duplicate)issue="重复列名，请检查表头";
            else if(!get(row,"用例别名").isBlank() || !get(row,"数据集别名").isBlank())
                issue="别名不明确，请使用用例序号和数据集 ID";
            else if(position==0)issue="缺少有效用例序号，不按名称匹配";
            else if(asset.isEmpty())issue="缺少有效数据集 ID";
            else if(version.isEmpty())issue="缺少有效数据版本 ID";
            else if(quantity<1 || quantity>10000)issue="数量应为 1 至 10000";
            rows.add(new Declaration(sheet+1,context.readRowHolder().getRowIndex()+1,position,asset,version,quantity,issue));
        }
        @Override public void doAfterAllAnalysed(AnalysisContext context) {
            if(rows.stream().noneMatch(row->row.sheet()==sheet+1)) {
                if(rows.size()>=500)throw new MSException("IMPORT_PARSE_LIMIT");
                rows.add(new Declaration(sheet+1,1,0,"","",0,"需求表没有记录"));
            }
        }
    }

    static List<Declaration> parse(MultipartFile file,List<Integer> sheets,long deadline) throws IOException {
        var rows=new ArrayList<Declaration>();
        for(int sheet:sheets) {
            if(System.nanoTime()>deadline)throw new MSException("IMPORT_PARSE_LIMIT");
            try(var stream=file.getInputStream()) {
                EasyExcel.read(stream,new Parser(deadline,sheet,rows)).sheet(sheet).doRead();
            }
        }
        return rows;
    }

    private Map<String,String> versions(String project,String user,Collection<String> ids,boolean lock) {
        if(ids.isEmpty())return Map.of();
        GlobalAssetAccess.Scope scope;
        try {scope=access.authorize(project,"TEST_DATA_ASSET:READ");}
        catch(MSException denied) {
            if("AGENT_RESOURCE_NOT_ACCESSIBLE".equals(denied.getMessage()))return Map.of();
            throw denied;
        }
        if(!scope.actorId().equals(user))throw AgentBusinessAccess.denied();
        var args=new ArrayList<Object>();
        args.add(scope.organizationId());
        args.addAll(ids);
        String sql="""
            SELECT a.id,a.current_version_id FROM data_asset a
            JOIN data_asset_version v ON v.asset_id=a.id AND v.id=a.current_version_id
            WHERE a.organization_id=? AND a.deleted=0 AND v.parse_status IN ('READY','SUCCESS')
              AND NOT EXISTS (SELECT 1 FROM data_asset_source_quarantine q WHERE q.asset_id=a.id AND q.restored=0)
              AND a.id IN (
            """+String.join(",",Collections.nCopies(ids.size(),"?"))+") ORDER BY a.id"+(lock?" FOR UPDATE":"");
        var versions=new HashMap<String,String>();
        jdbc.query(sql,(org.springframework.jdbc.core.RowCallbackHandler)rs ->
            versions.put(rs.getString(1),rs.getString(2)),args.toArray());
        return versions;
    }

    String freeze(String request,String project,String user,List<Declaration> declarations,Set<Integer> validPositions) {
        if(declarations.isEmpty())return request;
        var ids=new TreeSet<String>();
        var seen=new HashMap<List<Object>,Integer>();
        for(var d:declarations) {
            if(d.issue.isEmpty()) {
                ids.add(d.assetId);
                seen.merge(List.of(d.position,d.assetId),1,Integer::sum);
            }
        }
        var current=versions(project,user,ids,false);
        var rows=new ArrayList<Declaration>();
        for(var d:declarations) {
            String issue=d.issue;
            if(issue.isEmpty()) {
                if(!validPositions.contains(d.position))issue="没有对应的有效用例条目";
                else if(seen.get(List.of(d.position,d.assetId))>1)issue="同一用例重复声明该数据集";
                else if(!current.containsKey(d.assetId))issue="无读取权限或数据集不可用";
                else if(!d.versionId.equals(current.get(d.assetId)))issue="版本缺失或与当前数据版本不一致";
            }
            rows.add(new Declaration(d.sheet,d.row,d.position,d.assetId,d.versionId,d.quantity,issue));
        }
        var payload=JSON.parseObject(request,Map.class);
        payload.put(KEY,rows);
        return JSON.toJSONString(payload);
    }

    static List<Declaration> read(Object raw) {
        if(!(raw instanceof String request) || !request.contains("\""+KEY+"\""))return List.of();
        var rows=JSON.parseObject(request,Map.class).get(KEY);
        if(rows==null)return List.of();
        return Arrays.asList(JSON.parseObject(JSON.toJSONString(rows),Declaration[].class));
    }

    public record Choice(int sheet,int row,String caseId,long caseRevision,boolean confirmed) {}
    private record Target(String caseId,long revision) {}
    record Preview(Declaration declaration,String caseId,Long caseRevision,boolean bound,boolean selectable,String issue) {}

    private Map<Integer,Target> targets(String job,String project) {
        var targets=new HashMap<Integer,Target>();
        jdbc.query("""
            SELECT i.position,c.id,c.update_time FROM functional_import_item i
            JOIN functional_case c ON c.id=i.target_id AND c.project_id=? AND c.deleted=0
            WHERE i.job_id=? AND i.state='SUCCESS'
            """,(org.springframework.jdbc.core.RowCallbackHandler)rs ->
            targets.put(rs.getInt(1),new Target(rs.getString(2),rs.getLong(3))),project,job);
        return targets;
    }

    List<Preview> display(Map<String,Object> job,String user) {
        var rows=read(job.get("request_json"));
        if(rows.isEmpty())return List.of();
        String project=job.get("project_id").toString(),id=job.get("id").toString();
        var current=versions(project,user,rows.stream().filter(d->d.issue.isEmpty()).map(Declaration::assetId).distinct().toList(),false);
        boolean writable=permissions.userHasPermission(user,project,"FUNCTIONAL_CASE:READ+UPDATE");
        var targets=targets(id,project);
        var bound=new HashMap<List<Integer>,Target>();
        jdbc.query("""
            SELECT sheet_no,row_no,case_id,case_revision FROM functional_case_data_requirement
            WHERE job_id=? AND project_id=? AND actor_id=?
            """,(org.springframework.jdbc.core.RowCallbackHandler)rs ->
            bound.put(List.of(rs.getInt(1),rs.getInt(2)),new Target(rs.getString(3),rs.getLong(4))),id,project,user);
        boolean finalState=Set.of("COMPLETED","PARTIAL").contains(job.get("state"));
        boolean eligible=finalState && ((Number)job.get("expires_at")).longValue()>System.currentTimeMillis();
        var result=new ArrayList<Preview>();
        for(var d:rows) {
            Target target=targets.get(d.position);
            Target receipt=bound.get(List.of(d.sheet,d.row));
            String issue=d.issue;
            if(issue.isEmpty()) {
                if(!d.versionId.equals(current.get(d.assetId)))issue="数据版本或权限变化，请重新预检";
                else if(receipt!=null && !receipt.equals(target))issue="用例已变化，关联仅适用于原修订";
                else if(finalState && target==null)issue="用例未成功导入或已删除";
                else if(receipt==null && !writable)issue="缺少用例编辑权限";
                else if(finalState && receipt==null && !eligible)issue="预检已过期，请重新导入";
            }
            var selected=receipt!=null?receipt:target;
            result.add(new Preview(d,selected==null?null:selected.caseId,selected==null?null:selected.revision,
                receipt!=null,eligible && receipt==null && target!=null && issue.isEmpty(),issue));
        }
        return result;
    }

    // The owner job is locked by AgentCaseImportService. Job + sheet + row is the immutable receipt key.
    void bind(Map<String,Object> job,String user,Choice choice) {
        if(choice==null || !choice.confirmed || !Set.of("COMPLETED","PARTIAL").contains(job.get("state")))
            throw new MSException("请等待导入结束，再确认需要关联的行");
        String project=job.get("project_id").toString(), id=job.get("id").toString();
        if(!user.equals(job.get("user_id")) || !permissions.userHasPermission(user,project,"FUNCTIONAL_CASE:READ+UPDATE"))
            throw AgentBusinessAccess.denied();
        var d=read(job.get("request_json")).stream()
            .filter(row->row.sheet==choice.sheet && row.row==choice.row && row.issue.isEmpty())
            .findFirst().orElseThrow(()->new MSException("需求行未通过预检，不能关联"));
        var scope=access.authorize(project,"TEST_DATA_ASSET:READ");
        if(!scope.actorId().equals(user))throw AgentBusinessAccess.denied();
        var cases=jdbc.queryForList("""
            SELECT c.id FROM functional_import_item i
            JOIN functional_case c ON c.id=i.target_id AND c.deleted=0 AND c.project_id=?
            JOIN project p ON p.id=c.project_id AND p.organization_id=? AND p.deleted=0 AND p.enable=1
            WHERE i.job_id=? AND i.position=? AND i.state='SUCCESS' AND c.id=? AND c.update_time=? FOR UPDATE
            """,String.class,project,scope.organizationId(),id,d.position,choice.caseId,choice.caseRevision);
        if(cases.size()!=1 || !cases.getFirst().equals(choice.caseId))
            throw new MSException("成功导入的用例或修订已变化，请刷新后核对");
        if(!d.versionId.equals(versions(project,user,List.of(d.assetId),true).get(d.assetId)))
            throw new MSException("数据版本或访问权限已变化，请重新预检");
        var receipts=jdbc.queryForList("""
            SELECT case_id,case_revision FROM functional_case_data_requirement
            WHERE job_id=? AND sheet_no=? AND row_no=? FOR UPDATE
            """,id,d.sheet,d.row);
        if(!receipts.isEmpty()) {
            var previous=receipts.getFirst();
            if(!choice.caseId.equals(previous.get("case_id")) || choice.caseRevision!=((Number)previous.get("case_revision")).longValue())
                throw new MSException("该需求已有不同关联，请刷新后核对");
            return;
        }
        try {
            jdbc.update("""
                INSERT INTO functional_case_data_requirement
                (organization_id,project_id,case_id,case_revision,asset_id,version_id,quantity,job_id,sheet_no,row_no,actor_id,created_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                """,scope.organizationId(),project,choice.caseId,choice.caseRevision,d.assetId,d.versionId,d.quantity,
                id,d.sheet,d.row,user,System.currentTimeMillis());
        } catch(org.springframework.dao.DuplicateKeyException conflict) {
            throw new MSException("该用例修订已声明此数据集，不会覆盖原关联");
        }
    }

    void verify(Object raw,String project,String user) {
        var expected=new TreeMap<String,String>();
        for(var d:read(raw))if(d.issue.isEmpty())expected.put(d.assetId,d.versionId);
        if(!expected.isEmpty() && !expected.equals(versions(project,user,expected.keySet(),true)))
            throw new MSException("测试数据版本或访问权限已变化，请重新上传文件预检");
    }
}
