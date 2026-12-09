package io.metersphere.agent.service;

import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.system.utils.SessionUtils;
import org.apache.shiro.SecurityUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Package resources are project-scoped, unlike organization-wide business knowledge. */
@Service
public class AgentExecutionReuseAccess {
    private final JdbcTemplate jdbc;
    private final AgentBusinessAccess access;
    public AgentExecutionReuseAccess(JdbcTemplate jdbc,AgentBusinessAccess access){this.jdbc=jdbc;this.access=access;}
    public String authorize(String project,boolean write,String permission,String ignoredScope){
        if(AgentTokenContext.get()!=null)return access.project(project,permission,write);
        String user=SessionUtils.getUserId();
        if(user==null || !SecurityUtils.getSubject().isAuthenticated() || !access.userHasPermission(user,project,permission))throw AgentBusinessAccess.denied();
        Long count=jdbc.queryForObject("SELECT COUNT(*) FROM project WHERE id=? AND deleted=0"+(write?" AND enable=1":""),Long.class,project);
        if(count==null || count!=1)throw AgentBusinessAccess.denied();return user;
    }
}
