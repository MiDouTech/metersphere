package io.metersphere.agent.service;

import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.context.AnalysisContext;
import com.alibaba.excel.event.AnalysisEventListener;
import io.metersphere.functional.excel.domain.FunctionalCaseExcelData;
import io.metersphere.functional.request.RelationshipAddRequest;
import io.metersphere.functional.service.FunctionalCaseRelationshipEdgeService;
import io.metersphere.sdk.constants.PermissionConstants;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.sdk.util.JSON;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.*;
import java.util.function.Consumer;

/** Job-private definitions. Only business rows participate in follow-up membership and item numbering. */
@Service
public class CaseSetupImport {
    private static final String KEY = "setupPlan";
    private final JdbcTemplate jdbc;
    private final AgentBusinessAccess access;
    private final FunctionalCaseRelationshipEdgeService edges;

    public CaseSetupImport(JdbcTemplate jdbc, AgentBusinessAccess access, FunctionalCaseRelationshipEdgeService edges) {
        this.jdbc = jdbc;
        this.access = access;
        this.edges = edges;
    }

    record Guide(String code, int row, String name, String module, String condition, String steps,
                 String expected, String notes) {
        FunctionalCaseExcelData data() {
            var data = new FunctionalCaseExcelData();
            data.setModule(module);
            data.setTags(""); // Match the business listener's normalization before handleImportTags.
            data.setName(name);
            data.setPrerequisite(condition);
            data.setDescription(notes);
            data.setTextDescription(steps);
            data.setExpectedResult(expected);
            data.setCaseEditType("STEP");
            // The entire procedure has one final verification, even when it spans several lines.
            data.setSteps(JSON.toJSONString(List.of(Map.of("id",UUID.randomUUID().toString(),
                    "num",0,"desc",steps,"result",expected))));
            return data;
        }
    }

    static List<Guide> parse(MultipartFile file, List<Integer> sheets, long deadline) throws IOException {
        if (sheets.isEmpty()) return List.of();
        if (sheets.size()!=1) throw new MSException("请将前置用例合并到一个工作表");
        var guides = new LinkedHashMap<String,Guide>();
        var parser = new AnalysisEventListener<Map<Integer,String>>() {
            final Map<String,Integer> columns = new HashMap<>();
            @Override public void invokeHeadMap(Map<Integer,String> head, AnalysisContext context) {
                head.forEach((i,key) -> {
                    if (key != null && !key.isBlank() && columns.putIfAbsent(key.strip(),i) != null)
                        throw new MSException("前置用例表存在重复列名");
                });
                if (!columns.keySet().containsAll(List.of("前置编号","用例名称","步骤描述","预期结果")))
                    throw new MSException("前置用例表需包含前置编号、用例名称、步骤描述和预期结果");
            }
            private String value(Map<Integer,String> data, String column) {
                return Objects.toString(data.get(columns.getOrDefault(column,-1)),"").strip();
            }
            @Override public void invoke(Map<Integer,String> data, AnalysisContext context) {
                if (System.nanoTime() > deadline || guides.size() >= 500)
                    throw new MSException("前置用例超过 500 条或解析超时，请拆分文件");
                int row = context.readRowHolder().getRowIndex()+1;
                String at = "前置用例第 " + row + " 行";
                String code = value(data,"前置编号");
                if (!code.matches("[A-Za-z0-9_-]{1,64}")) throw new MSException(at+"请填写有效前置编号");
                if (guides.containsKey(code)) throw new MSException(at+"与第 "+guides.get(code).row()+" 行编号重复");
                String name = value(data,"用例名称"), steps = value(data,"步骤描述"), expected = value(data,"预期结果");
                if (name.isBlank() || name.length()>255 || steps.isBlank() || expected.isBlank())
                    throw new MSException(at+"需填写名称（至多255字）、步骤和预期结果");
                if (!value(data,"前置用例").isEmpty() || !value(data,"用例ID").isEmpty())
                    throw new MSException(at+"只接受新建指引。已有指引请在业务表使用 ID:编号");
                String path = value(data,"所属模块").replaceFirst("^/+","").replaceFirst("^AI 造数指引(?:/|$)","");
                if (path.length()>90 || path.split("/",-1).length>7 || (!path.isEmpty() && Arrays.stream(path.split("/",-1))
                        .anyMatch(part -> part.isBlank() || part.length()>100 || Set.of(".","..").contains(part))))
                    throw new MSException(at+"所属模块路径无效");
                String module = "/AI 造数指引" + (path.isEmpty() ? "" : "/"+path);
                guides.put(code,new Guide(code,row,name,module,value(data,"适用条件"),steps,expected,value(data,"备注")));
            }
            @Override public void doAfterAllAnalysed(AnalysisContext context) { }
        };
        try (var in = file.getInputStream()) {
            EasyExcel.read(in,parser).sheet(sheets.getFirst()).doRead();
        }
        return List.copyOf(guides.values());
    }

    static List<String> references(FunctionalCaseExcelData item) {
        String raw = item.getSetupReferences();
        if (raw == null || raw.isBlank()) return List.of();
        List<String> ids = Arrays.stream(raw.split("[,，\\r\\n]+")).map(String::strip)
                .filter(s -> !s.isEmpty()).distinct().toList();
        if (ids.isEmpty() || ids.size()>20 || ids.stream().anyMatch(s -> !s.matches("[A-Za-z0-9_-]{1,64}|ID:[1-9][0-9]{0,17}")))
            throw new MSException(item.getSetupLocation()+"前置引用格式错误或超过20条");
        return ids;
    }

    record Target(String id, long revision) {}
    record Plan(Map<String,Guide> guides, Map<String,Target> targets, int links, int existing, int linked) {}

    private void authorize(String project,String user) {
        if (!access.userHasPermission(user,project,PermissionConstants.FUNCTIONAL_CASE_READ_UPDATE)
                || !access.userHasPermission(user,project,PermissionConstants.FUNCTIONAL_CASE_READ))
            throw AgentBusinessAccess.denied();
    }

    private Target existing(String project, String code, String at) {
        var found = jdbc.query("SELECT id,update_time FROM functional_case WHERE project_id=? AND num=? AND latest=1 AND deleted=0",
                (rs,n)->new Target(rs.getString(1),rs.getLong(2)),project,Long.parseLong(code.substring(3)));
        if (found.size()!=1) throw new MSException(at+"已有前置用例不可用，请检查当前项目及编号");
        return found.getFirst();
    }

    String freeze(String request,String project,String user,List<Guide> definitions,List<FunctionalCaseExcelData> items) {
        authorize(project,user);
        var guides = new LinkedHashMap<String,Guide>();
        definitions.forEach(d->guides.put(d.code(),d));
        var targets = new LinkedHashMap<String,Target>();
        var used = new HashSet<String>();
        int links = 0, existingCount = 0;
        for (var item:items) {
            for (String ref:references(item)) {
                links++;
                if (ref.startsWith("ID:")) {
                    existingCount++;
                    var target = targets.computeIfAbsent(ref,k->existing(project,k,item.getSetupLocation()));
                    if (target.id().equals(item.getNum())) throw new MSException(item.getSetupLocation()+"不能关联自身");
                } else if (!guides.containsKey(ref)) {
                    throw new MSException(item.getSetupLocation()+"找不到前置编号 "+ref);
                } else used.add(ref);
            }
        }
        for (var guide:definitions) if (!used.contains(guide.code()))
            throw new MSException("前置用例第 "+guide.row()+" 行未被待导入业务用例引用，请检查或移除");
        return store(request,new Plan(guides,targets,links,existingCount,0));
    }

    private static String store(String raw,Plan plan) {
        var data = JSON.parseObject(raw,Map.class);
        data.put(KEY,plan);
        String encoded = JSON.toJSONString(data);
        if (encoded.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 12 * 1024 * 1024)
            throw new MSException("前置指引内容过大，请拆分文件");
        return encoded;
    }

    private static Plan read(Object raw) {
        if (!(raw instanceof String text) || !text.contains("\""+KEY+"\"")) return null;
        var value = JSON.parseObject(text,Map.class).get(KEY);
        return value==null ? null : JSON.parseObject(JSON.toJSONString(value),Plan.class);
    }

    static Map<String,Integer> summary(Object raw) {
        var plan = read(raw);
        return plan==null ? Map.of() : Map.of("guides",plan.guides().size(),"links",plan.links(),
                "existing",plan.existing(),"linked",plan.linked());
    }

    // Called with the job row locked, in the business item's transaction.
    void link(Map<String,Object> job,FunctionalCaseExcelData data,String source,Consumer<FunctionalCaseExcelData> create) {
        var refs = references(data);
        if (refs.isEmpty()) return;
        String project = (String)job.get("project_id"), user = (String)job.get("user_id");
        authorize(project,user);
        String raw = (String)job.get("request_json");
        Plan plan = Objects.requireNonNull(read(raw));
        var targets = new LinkedHashMap<>(plan.targets());
        var ids = new LinkedHashSet<String>();
        for (String ref:refs) {
            var target = targets.get(ref);
            if (target==null) {
                var guide = Objects.requireNonNull(plan.guides().get(ref)).data();
                create.accept(guide);
                String id = Objects.requireNonNull(guide.getImportedCaseId());
                long revision = jdbc.queryForObject("SELECT update_time FROM functional_case WHERE project_id=? AND id=?",
                        Long.class,project,id);
                target = new Target(id,revision);
                targets.put(ref,target);
            }
            var versions = jdbc.queryForList("SELECT update_time FROM functional_case WHERE id=? AND project_id=? AND latest=1 AND deleted=0 FOR UPDATE",
                    Long.class,target.id(),project);
            if (versions.size()!=1 || versions.getFirst()!=target.revision() || target.id().equals(source))
                throw new MSException("前置用例已变化，请重新预检");
            ids.add(target.id());
        }
        var direct = jdbc.queryForList("SELECT target_id FROM functional_case_relationship_edge WHERE source_id=?",
                String.class,source);
        ids.removeAll(direct);
        if (!ids.isEmpty()) {
            var request = new RelationshipAddRequest();
            request.setId(source);
            request.setProjectId(project);
            request.setType("PRE");
            edges.add(request,List.copyOf(ids),user);
        }
        var updated = new Plan(plan.guides(),targets,plan.links(),plan.existing(),plan.linked()+refs.size());
        if (jdbc.update("UPDATE functional_import_job SET request_json=? WHERE id=?",store(raw,updated),job.get("id"))!=1)
            throw new MSException("前置关联进度未保存");
    }
}
