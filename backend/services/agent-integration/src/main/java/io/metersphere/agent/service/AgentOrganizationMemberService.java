package io.metersphere.agent.service;

import io.metersphere.agent.security.AgentTokenProjectAccess;
import io.metersphere.sdk.constants.PermissionConstants;
import io.metersphere.sdk.exception.MSException;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Read-only lookup for the organization project member picker. Never search by account or contact. */
@Service
public class AgentOrganizationMemberService {
    private final JdbcTemplate jdbc;
    private final AgentBusinessAccess access;
    private final AgentProjectService projects;

    public AgentOrganizationMemberService(JdbcTemplate jdbc, AgentBusinessAccess access, AgentProjectService projects) {
        this.jdbc=jdbc;
        this.access=access;
        this.projects=projects;
    }

    private static final String MATCHES = """
            SELECT u.id FROM `user` u
            WHERE u.enable=1 AND u.deleted=0 AND u.name=?
              AND CAST(u.name AS BINARY(1024))=CAST(? AS BINARY(1024))
              AND EXISTS (SELECT 1 FROM user_role_relation rel
                  JOIN user_role r ON r.id=rel.role_id AND r.type='ORGANIZATION' AND r.enabled=1
                  WHERE rel.user_id=u.id AND rel.source_id=?)
            """;

    private static boolean safeId(String id) {
        return id!=null && id.matches("[a-zA-Z0-9_.:-]{1,64}")
                && !id.replace("-","").replace(".","").matches("[0-9]{7,15}");
    }

    private void authorize(String org, Map<String,Object> args) {
        var token=access.activeToken();
        String actor=access.organization(org, PermissionConstants.ORGANIZATION_PROJECT_READ,
                PermissionConstants.SYSTEM_ORGANIZATION_PROJECT_READ);
        if(!Objects.equals(actor,token.getUserId())) throw AgentBusinessAccess.denied();
        boolean unrestricted=AgentTokenProjectAccess.allowsAll(token);
        // A malformed non-empty whitelist must not degrade to organization-wide visibility.
        if(unrestricted && token.getProjectIds()!=null && !token.getProjectIds().isBlank()
                && !"[]".equals(token.getProjectIds().replaceAll("\\s",""))) throw AgentBusinessAccess.denied();
        if(!unrestricted || args.containsKey("sourceProjectId")) {
            String project=AgentStatusService.text(args,"sourceProjectId",64);
            if(!AgentTokenProjectAccess.allows(token,project)
                    || !project.equals(projects.resolveProjectId(project,"ID"))
                    || !Long.valueOf(1).equals(jdbc.queryForObject("""
                            SELECT COUNT(*) FROM project WHERE id=? AND organization_id=? AND deleted=0 AND enable=1
                            """,Long.class,project,org))) throw AgentBusinessAccess.denied();
        }
    }

    public Map<String,Object> lookup(Map<String,Object> args) {
        String org=AgentStatusService.text(args,"organizationId",64);
        String name=AgentStatusService.text(args,"name",128);
        if(name.codePoints().anyMatch(Character::isISOControl)
                || !(args.getOrDefault("page",1) instanceof Number page)
                || page.intValue()<1 || page.intValue()>10000 || page.intValue()!=page.doubleValue())
            throw new MSException("AGENT_VALIDATION_ERROR");
        authorize(org,args);
        if(args.containsKey("selectedUserId")) {
            String selected=AgentStatusService.text(args,"selectedUserId",64);
            if(!safeId(selected) || !jdbc.queryForList(MATCHES+" AND u.id=?",String.class,name,name,org,selected)
                    .equals(List.of(selected))) throw AgentBusinessAccess.denied();
            return Map.of("status","SELECTED","userId",selected);
        }
        var ids=jdbc.queryForList(MATCHES+" ORDER BY u.id LIMIT 51 OFFSET ?",String.class,
                name,name,org,(page.intValue()-1)*50);
        var candidates=ids.stream().limit(50).filter(AgentOrganizationMemberService::safeId).toList();
        boolean hidden=candidates.size()!=Math.min(50,ids.size());
        var result=new LinkedHashMap<String,Object>();
        result.put("candidateUserIds",candidates);
        result.put("page",page.intValue());
        result.put("hasMore",ids.size()>50);
        result.put("hasRestrictedIds",hidden);
        if(page.intValue()==1 && ids.size()==1 && !hidden) {
            result.put("status","UNIQUE");
            result.put("userId",ids.getFirst());
        } else {
            result.put("status",ids.isEmpty()?"NO_MATCH":hidden && candidates.isEmpty()?"RESTRICTED":"AMBIGUOUS");
        }
        return result;
    }
}
