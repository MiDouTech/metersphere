package io.metersphere.agent.service;

import io.metersphere.sdk.exception.MSException;
import org.springframework.stereotype.Service;
import java.time.Instant;
import java.util.*;

/** Qualification is separate from business verification and execution outcome. */
@Service
public class DatasetAdmissionService {
    public Map<String,Object> assess(Map<String,Object> dataset) {
        var reasons = new ArrayList<String>();
        String name = text(dataset.get("name"));
        if (!validBusinessName(name))
            reasons.add("请填写能说明数据内容的中文业务名称");
        for (String key : List.of("summary", "purpose", "usageInstructions", "environmentRef"))
            if (text(dataset.get(key)).isBlank()) reasons.add("请补充" + label(key));
            else if(text(dataset.get(key)).length()>("environmentRef".equals(key)?128:2000))throw new MSException("复用说明字段格式或长度无效");
        Object raw = dataset.get("records");
        if (!(raw instanceof List<?> records) || records.isEmpty() || records.size() > 500)
            return Map.of("admissionStatus", "PENDING_CONFIRMATION", "reasons", List.of("请提供1到500条业务数据"), "records", List.of());
        var projected = new ArrayList<Map<String,Object>>();
        var keys = new HashSet<String>();
        int reusable = 0, unavailable = 0;
        for (Object entry : records) {
            if (!(entry instanceof Map<?,?> record)) throw new MSException("业务数据记录格式无效");
            var missing = new ArrayList<String>(reasons);
            for (String key : List.of("recordKey", "name", "sourceObjectId", "reusePurpose", "reuseConditions"))
                if (text(record.get(key)).isBlank()) missing.add("请补充" + label(key));
                else if(text(record.get(key)).length()>2000)throw new MSException("复用说明字段格式或长度无效");
            if(!validBusinessName(text(record.get("name"))))missing.add("请填写能说明条目内容的中文业务名称");
            String key = text(record.get("recordKey"));
            if (!key.isBlank() && !keys.add(key)) throw new MSException("数据条目标识不能重复");
            if (!(record.get("values") instanceof Map<?,?> values) || values.isEmpty()) missing.add("请补充具体数据字段");
            String cleanup = text(record.get("cleanupStatus"));
            if (!"RETAINED".equals(cleanup)) missing.add("请确认数据尚未清理");
            if ("VERIFIED".equals(record.get("verificationStatus")))
                throw new MSException("提交声明不能设置为已核验，请通过核验操作确认");
            boolean expired = false;
            if (record.get("validUntil") != null) {
                try { expired = !Instant.parse(text(record.get("validUntil"))).isAfter(Instant.now()); }
                catch (RuntimeException invalid) { throw new MSException("有效期格式无效，请使用UTC时间"); }
            }
            String state;
            if (expired || "EXPIRED".equals(record.get("availability"))) state = "EXPIRED";
            else if ("CLEANED".equals(cleanup) || "FAILED".equals(record.get("verificationStatus"))
                    || "UNAVAILABLE".equals(record.get("availability"))) state = "UNAVAILABLE";
            else state = missing.isEmpty() ? "REUSABLE" : "PENDING_CONFIRMATION";
            if ("REUSABLE".equals(state)) reusable++;
            if (Set.of("UNAVAILABLE", "EXPIRED").contains(state)) unavailable++;
            var item = new LinkedHashMap<String,Object>();
            record.forEach((k,v) -> item.put(String.valueOf(k),v));
            item.put("availability", state);
            item.put("verificationStatus", "DECLARED");
            item.put("reasons", missing);
            projected.add(item);
        }
        return Map.of("admissionStatus", reusable > 0 ? "REUSABLE" : unavailable == records.size() ? "UNAVAILABLE" : "PENDING_CONFIRMATION",
                "reasons", reasons, "records", projected, "acceptedRecordCount", reusable,
                "pendingRecordCount", records.size() - reusable - unavailable,
                "requiresBusinessVerification", true);
    }

    private static String text(Object value) { return value instanceof String s ? s.trim() : ""; }
    static boolean validBusinessName(String name) {
        return name.length()>=2&&name.length()<=100&&name.matches(".*[\\p{IsHan}].*")&&!name.matches(".*[\\p{Cntrl}/\\\\\"].*");
    }
    private static String label(String field) {
        return Map.of("summary","主要内容说明","purpose","后续测试用途","usageInstructions","使用步骤","environmentRef","适用环境",
            "recordKey","条目标识","name","记录名称","sourceObjectId","来源对象编号","reusePurpose","复用用途","reuseConditions","复用条件").get(field);
    }
}
