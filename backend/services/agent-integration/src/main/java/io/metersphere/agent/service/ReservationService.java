package io.metersphere.agent.service;


import com.fasterxml.jackson.databind.node.ObjectNode;
import io.metersphere.sdk.constants.PermissionConstants;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(rollbackFor=Exception.class,isolation=Isolation.READ_COMMITTED)
public class ReservationService {
    private final JdbcTemplate jdbc;
    private final GlobalAssetAccess global;
    private final AgentExecutionReuseAccess projects;
    private final DataAssetService assets;
    private final DataAssetRecordService records;

    public ReservationService(JdbcTemplate jdbc, GlobalAssetAccess global, AgentExecutionReuseAccess projects,
                              DataAssetService assets, DataAssetRecordService records) {
        this.jdbc=jdbc;
        this.global=global;
        this.projects=projects;
        this.assets=assets;
        this.records=records;
    }

    public record Command(String projectId, String requestId, String operation, String reservationId,
                          int revision, String assetId, String versionId, int page, String recordKey,
                          int minutes, boolean confirmed, String planId, String caseId, Long caseRevision) {
        public Command(String projectId, String requestId, String operation, String reservationId,
                       int revision, String assetId, String versionId, int page, String recordKey,
                       int minutes, boolean confirmed) {
            this(projectId,requestId,operation,reservationId,revision,assetId,versionId,page,recordKey,
                    minutes,confirmed,null,null,null);
        }
    }
    public record Item(String id, String assetId, String versionId, String systemId, String environmentId,
                       String merchantId, String objectType, String reference, String state,
                       int revision, long expiresAt, String planId, String caseId, Long caseRevision) {}
    private record Identity(String system,String environment,String merchant,String type,String key,long deadline) {}

    private static void require(boolean ok, String message) {
        if(!ok) throw new BusinessGovernanceException("RESERVATION_INVALID",message);
    }

    private static boolean id(String text) {
        return text!=null && text.matches("[A-Za-z0-9_-]{1,64}");
    }

    private static String hash(String... parts) {
        return DigestUtils.sha256Hex(String.join("\n",parts).getBytes(StandardCharsets.UTF_8));
    }

    private GlobalAssetAccess.Scope scope(String project, boolean write) {
        require(id(project),"请先选择项目");
        var scope=global.authorize(project,"TEST_DATA_ASSET:READ");
        String actor=projects.authorize(project,false,"AI_EXECUTION:READ",null);
        if (!scope.actorId().equals(actor)) throw AgentBusinessAccess.denied();
        if (write) {
            var writable=global.authorize(project,"TEST_DATA_ASSET:READ+UPDATE");
            if(!scope.equals(writable) || !actor.equals(projects.authorize(project,true,"AI_EXECUTION:RUN",null)))
                throw AgentBusinessAccess.denied();
        }
        return scope;
    }

    private static String field(Object raw) {
        String value=Objects.toString(raw,"");
        require((raw instanceof String || raw instanceof Integer || raw instanceof Long)
            && value.matches("[a-zA-Z0-9_.:-]{1,128}"),"业务记录须包含系统、环境、商户、对象类型和来源对象编号");
        return value;
    }

    private static long deadline(Object raw) {
        if(raw==null || "".equals(raw)) return Long.MAX_VALUE;
        try { return Instant.parse(raw.toString()).toEpochMilli(); }
        catch(RuntimeException error) {
            throw new BusinessGovernanceException("RESERVATION_INVALID","数据有效期无效，请先更新数据",error);
        }
    }

    private Identity identity(Command c, GlobalAssetAccess.Scope owner) {
        require(id(c.assetId) && id(c.versionId) && c.page>0 && c.page<=1000
            && c.recordKey!=null && c.recordKey.matches("[0-9a-f]{64}:[1-9][0-9]{0,5}")
            && c.minutes>=1 && c.minutes<=120,"请选择有效记录和 1 至 120 分钟的租期");
        var asset=assets.resolveForProject(c.projectId,c.assetId,c.versionId);
        require(c.versionId.equals(asset.get("currentVersionId")),"数据版本已变化，请重新选择");
        var reuse=(Map<?,?>)asset.get("reuse");
        var page=records.page(c.projectId,c.assetId,c.versionId,c.page,100);
        var row=((List<?>)page.get("items")).stream().map(item -> (Map<?,?>)item)
            .filter(item -> c.recordKey.equals(item.get("recordKey"))).findFirst()
            .orElseThrow(() -> new BusinessGovernanceException("RESERVATION_INVALID","所选记录已变化，请刷新"));
        require(Boolean.FALSE.equals(row.get("used")) && row.get("content") instanceof Map<?,?>,
            "记录已使用或不是结构化业务实例");
        var record=(Map<?,?>)row.get("content");
        require("RETAINED".equals(record.get("cleanupStatus")) && !"FAILED".equals(record.get("verificationStatus"))
            && (record.get("availability")==null || "REUSABLE".equals(record.get("availability")))
            && record.get("values") instanceof Map<?,?>,"该记录尚未确认保留或不可复用");
        var values=(Map<?,?>)record.get("values");
        String env=field(values.get("environmentId"));
        require(env.equals(reuse.get("environmentRef")),"记录和数据集的环境标识不一致");
        var environments=jdbc.queryForList("""
            SELECT environment_id FROM ai_environment_execution_profile
            WHERE organization_id=? AND project_id=? AND environment_id=? AND enabled=1
              AND environment_type IN ('TEST','STAGING') AND production_allowed=0 FOR UPDATE
            """,String.class,owner.organizationId(),c.projectId,env);
        require(environments.contains(env),"该环境未获得当前项目的非生产执行授权");
        return new Identity(field(values.get("systemId")),env,field(values.get("merchantId")),
            field(values.get("objectType")),field(record.get("sourceObjectId")),
            Math.min(deadline(record.get("validUntil")),deadline(reuse.get("validUntil"))));
    }

    private void requirePlanAccess(Command c,GlobalAssetAccess.Scope owner) {
        for(String permission:List.of(PermissionConstants.TEST_PLAN_READ,PermissionConstants.FUNCTIONAL_CASE_READ)) {
            if(!owner.actorId().equals(projects.authorize(c.projectId,false,permission,null)))
                throw AgentBusinessAccess.denied();
        }
    }

    private void checkDemand(Command c,GlobalAssetAccess.Scope owner) {
        // Lock the persisted membership and its current source revision before claiming a slot.
        var members=jdbc.query("""
                SELECT p.id,c.id FROM test_plan p
                JOIN project pr ON pr.id=p.project_id
                JOIN test_plan_functional_case r ON r.test_plan_id=p.id
                JOIN functional_case c ON c.id=r.functional_case_id AND c.project_id=p.project_id
                WHERE pr.organization_id=? AND pr.deleted=0 AND pr.enable=1
                  AND p.project_id=? AND p.id=? AND p.type='TEST_PLAN'
                  AND p.status IN ('NOT_ARCHIVED','PREPARED','UNDERWAY','COMPLETED')
                  AND c.id=? AND c.deleted=0 AND c.latest=1 AND c.update_time=?
                LIMIT 1 FOR UPDATE
                """,(rs,i)->c.planId.equals(rs.getString(1)) && c.caseId.equals(rs.getString(2)),
                owner.organizationId(),c.projectId,c.planId,c.caseId,c.caseRevision);
        if(members.size()!=1 || !members.getFirst())
            throw new BusinessGovernanceException("RESERVATION_PLAN_CONFLICT","计划关联或用例修订已变化，请重新选择计划需求");

        // All actors and all collections of this case share one declared quantity.
        var demand=jdbc.queryForList("""
                SELECT quantity FROM functional_case_data_requirement
                WHERE organization_id=? AND project_id=? AND case_id=? AND case_revision=?
                  AND asset_id=? AND version_id=? FOR UPDATE
                """,Integer.class,owner.organizationId(),c.projectId,c.caseId,c.caseRevision,c.assetId,c.versionId);
        if(demand.size()!=1 || demand.getFirst()<1 || demand.getFirst()>10000)
            throw new BusinessGovernanceException("RESERVATION_DEMAND_CONFLICT","未找到该修订和数据版本的有效需求，请重新核对");
        // An expired HELD instance remains isolated until VERIFY_UNUSED. Consumption also uses a slot.
        long used=jdbc.queryForObject("""
                SELECT COUNT(*) FROM agent_business_reservation
                WHERE organization_id=? AND project_id=? AND plan_id=? AND case_id=? AND case_revision=?
                  AND asset_id=? AND version_id=? AND state<>'RELEASED'
                """,Long.class,owner.organizationId(),c.projectId,c.planId,c.caseId,c.caseRevision,c.assetId,c.versionId);
        if(used>=demand.getFirst())
            throw new BusinessGovernanceException("RESERVATION_QUANTITY_CONFLICT","该计划用例的需求量已满，请核对占用、待核实及已消耗记录");
    }
    private void acquire(Command c, GlobalAssetAccess.Scope owner, String reservationId) {
        require(c.revision==0 && c.reservationId==null,"请重新选择数据记录");
        if(c.planId!=null) requirePlanAccess(c,owner);
        var key=identity(c,owner);
        if(c.planId!=null) checkDemand(c,owner);
        String fingerprint=hash(owner.organizationId(),key.system,key.environment,key.merchant,key.type,key.key);
        long now=System.currentTimeMillis(), expiry=now+c.minutes*60_000L;
        require(expiry<=key.deadline,"记录已过期或剩余有效期不足，请缩短租期或更换记录");
        int count=jdbc.update("""
            INSERT IGNORE INTO agent_business_reservation
            (id,organization_id,project_id,actor_id,asset_id,version_id,record_key,system_ref,
             environment_ref,merchant_ref,object_type,instance_hash,active_hash,state,revision,created_at,expires_at,plan_id,case_id,case_revision)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,'HELD',1,?,?,?,?,?)
            """,reservationId,owner.organizationId(),c.projectId,owner.actorId(),c.assetId,c.versionId,c.recordKey,
            key.system,key.environment,key.merchant,key.type,fingerprint,fingerprint,now,expiry,c.planId,c.caseId,c.caseRevision);
        if(count!=1) throw new BusinessGovernanceException("RESERVATION_BUSY_CONFLICT",
            "该实例已占用、待核实或已消费，请改选其他实例");
    }

    private static final String SELECT="""
        SELECT * FROM agent_business_reservation WHERE organization_id=? AND project_id=? AND actor_id=?
        """;

    private Item item(java.sql.ResultSet rs,int index) throws java.sql.SQLException {
        String state=rs.getString("state");
        long expiry=rs.getLong("expires_at");
        if("HELD".equals(state) && expiry<=System.currentTimeMillis())state="EXPIRED";
        return new Item(rs.getString("id"),rs.getString("asset_id"),rs.getString("version_id"),
            rs.getString("system_ref"),rs.getString("environment_ref"),rs.getString("merchant_ref"),
            rs.getString("object_type"),rs.getString("instance_hash").substring(0,12),
            state,rs.getInt("revision"),expiry,rs.getString("plan_id"),rs.getString("case_id"),
            rs.getObject("case_revision",Long.class));
    }

    public List<Item> list(String project,int page) {
        var owner=scope(project,false);
        require(page>0 && page<=100000,"页码无效");
        return jdbc.query(SELECT+" ORDER BY created_at DESC,id DESC LIMIT 20 OFFSET ?",this::item,
            owner.organizationId(),project,owner.actorId(),(page-1)*20);
    }

    private Item locked(String project,GlobalAssetAccess.Scope owner,String id) {
        return jdbc.query(SELECT+" AND id=? FOR UPDATE",this::item,owner.organizationId(),project,owner.actorId(),id)
            .stream().findFirst().orElseThrow(AgentBusinessAccess::denied);
    }

    private void transition(Command c, GlobalAssetAccess.Scope owner) {
        var current=locked(c.projectId,owner,c.reservationId);
        boolean held="HELD".equals(current.state);
        boolean isolated=Set.of("EXPIRED","UNKNOWN").contains(current.state);
        boolean allowed=switch(c.operation) {
            case "CONSUME","RELEASE","UNKNOWN" -> held;
            case "VERIFY_USED","VERIFY_UNUSED" -> isolated;
            default -> false;
        };
        if(!allowed || current.revision!=c.revision)
            throw new BusinessGovernanceException("RESERVATION_STATE_CONFLICT","占用状态已变化，请刷新后核实实际结果");
        boolean used=Set.of("CONSUME","VERIFY_USED").contains(c.operation);
        boolean release=Set.of("RELEASE","VERIFY_UNUSED").contains(c.operation);
        String state=used?"CONSUMED":release?"RELEASED":"UNKNOWN";
        int changed=jdbc.update("""
            UPDATE agent_business_reservation SET state=?,revision=revision+1,
            active_hash=CASE WHEN ?=1 THEN NULL ELSE active_hash END
            WHERE id=? AND revision=? AND (state<>'HELD' OR expires_at>? OR ?=1)
            """,state,release?1:0,current.id,c.revision,System.currentTimeMillis(),isolated?1:0);
        if(changed!=1) throw new BusinessGovernanceException("RESERVATION_STATE_CONFLICT","租约已到期，请先核实实际结果");
        if(used) jdbc.update("""
            INSERT IGNORE INTO data_asset_record_usage(asset_id,record_key,used_time,actor_id)
            SELECT asset_id,record_key,?,actor_id FROM agent_business_reservation WHERE id=?
            """,System.currentTimeMillis(),current.id);
    }

    public Item apply(Command c) {
        var owner=scope(c.projectId,true);
        boolean reserve="RESERVE".equals(c.operation);
        require(c.confirmed && id(c.requestId) && c.operation!=null && c.operation.matches("[A-Z_]{1,24}")
            && (reserve || id(c.reservationId)),"请核对操作、请求号和确认状态");
        String reservation=reserve?UUID.randomUUID().toString():c.reservationId;
        boolean bound=c.planId!=null || c.caseId!=null || c.caseRevision!=null;
        require(!bound || (reserve && id(c.planId) && id(c.caseId) && c.caseRevision!=null && c.caseRevision>0),
            "计划预约须同时提供计划、用例及当前修订，其他操作请仅使用预约编号");
        ObjectNode payload=DataAssetJson.mapper().valueToTree(c);
        // Keep request fingerprints from before migration 195 replayable.
        if(!bound) payload.remove(List.of("planId","caseId","caseRevision"));
        String fingerprint=DigestUtils.sha256Hex(payload.toString());
        int inserted=jdbc.update("""
            INSERT IGNORE INTO agent_business_reservation_event
            (organization_id,actor_id,request_id,project_id,reservation_id,fingerprint,operation,created_at)
            VALUES (?,?,?,?,?,?,?,?)
            """,owner.organizationId(),owner.actorId(),c.requestId,c.projectId,reservation,fingerprint,c.operation,System.currentTimeMillis());
        if(inserted==0) {
            var event=jdbc.queryForMap("""
                SELECT fingerprint,reservation_id FROM agent_business_reservation_event
                WHERE organization_id=? AND actor_id=? AND request_id=? FOR UPDATE
                """,owner.organizationId(),owner.actorId(),c.requestId);
            if(!fingerprint.equals(event.get("fingerprint")))
                throw new BusinessGovernanceException("RESERVATION_REQUEST_CONFLICT","该请求号已用于其他操作");
            return locked(c.projectId,owner,event.get("reservation_id").toString());
        }
        if(reserve) acquire(c,owner,reservation);
        else transition(c,owner);
        return locked(c.projectId,owner,reservation);
    }
}
