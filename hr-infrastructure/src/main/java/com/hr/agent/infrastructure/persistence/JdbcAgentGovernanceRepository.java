package com.hr.agent.infrastructure.persistence;

import com.hr.agent.domain.agent.AgentDomainModels.AgentAuditLog;
import com.hr.agent.domain.agent.AgentDomainModels.AgentGovernanceRepository;
import com.hr.agent.domain.agent.AgentDomainModels.ChatSession;
import com.hr.agent.domain.agent.AgentDomainModels.Decision;
import com.hr.agent.domain.agent.AgentDomainModels.PermissionPolicy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Repository
public class JdbcAgentGovernanceRepository implements AgentGovernanceRepository {

    private final JdbcTemplate jdbc;

    public JdbcAgentGovernanceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public ChatSession saveSession(ChatSession s) {
        jdbc.update("""
                UPDATE hr_chat_session SET agent_id=?, title=?, status=?, updated_at=NOW() WHERE id=?
                """, s.agentId(), s.title(), s.status(), s.id());
        if (jdbc.queryForObject("SELECT COUNT(*) FROM hr_chat_session WHERE id=?", Integer.class, s.id()) == 0) {
            jdbc.update("""
                    INSERT INTO hr_chat_session (id, user_id, agent_id, title, status, created_at, updated_at)
                    VALUES (?,?,?,?,?,NOW(),NOW())
                    """, s.id(), s.userId(), s.agentId(), s.title(), s.status());
        }
        return s;
    }

    @Override
    public ChatSession findSession(String sessionId) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM hr_chat_session WHERE id=?", sessionId);
        return rows.isEmpty() ? null : mapSession(rows.get(0));
    }

    @Override
    public List<ChatSession> findSessions(String userId) {
        String sql = "SELECT * FROM hr_chat_session" + (userId == null || userId.isBlank() ? "" : " WHERE user_id=?") + " ORDER BY updated_at DESC LIMIT 100";
        List<Map<String, Object>> rows = userId == null || userId.isBlank()
                ? jdbc.queryForList(sql) : jdbc.queryForList(sql, userId);
        return rows.stream().map(this::mapSession).toList();
    }

    @Override
    public void deleteSession(String sessionId) {
        jdbc.update("DELETE FROM hr_chat_session WHERE id=?", sessionId);
    }

    @Override
    public AgentAuditLog saveAudit(AgentAuditLog log) {
        jdbc.update("""
                INSERT INTO hr_agent_audit (id, session_id, user_id, agent_id, event_type, tool_name,
                  tool_input, tool_output, decision, cost_ms, created_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,NOW())
                """, log.id(), log.sessionId(), log.userId(), log.agentId(), log.eventType(),
                log.toolName(), truncate(log.toolInput()), truncate(log.toolOutput()),
                log.decision(), log.costMs());
        return log;
    }

    @Override
    public List<AgentAuditLog> findAudits(String sessionId, String userId, String toolName, int limit) {
        StringBuilder sql = new StringBuilder("SELECT * FROM hr_agent_audit WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (sessionId != null && !sessionId.isBlank()) { sql.append(" AND session_id=?"); args.add(sessionId); }
        if (userId != null && !userId.isBlank()) { sql.append(" AND user_id=?"); args.add(userId); }
        if (toolName != null && !toolName.isBlank()) { sql.append(" AND tool_name=?"); args.add(toolName); }
        sql.append(" ORDER BY created_at DESC LIMIT ?");
        args.add(Math.min(Math.max(1, limit), 500));
        return jdbc.queryForList(sql.toString(), args.toArray()).stream().map(r -> new AgentAuditLog(
                RowSupport.str(r, "id"), RowSupport.str(r, "session_id"), RowSupport.str(r, "user_id"),
                RowSupport.str(r, "agent_id"), RowSupport.str(r, "event_type"), RowSupport.str(r, "tool_name"),
                RowSupport.str(r, "tool_input"), RowSupport.str(r, "tool_output"), RowSupport.str(r, "decision"),
                RowSupport.longNum(r, "cost_ms"), RowSupport.time(r, "created_at"))).toList();
    }

    @Override
    public List<PermissionPolicy> findPermissionPolicies(String roleCode) {
        String sql = "SELECT * FROM hr_permission_policy" + (roleCode == null || roleCode.isBlank() ? "" : " WHERE role_code=?") + " ORDER BY id";
        List<Map<String, Object>> rows = roleCode == null || roleCode.isBlank()
                ? jdbc.queryForList(sql) : jdbc.queryForList(sql, roleCode);
        return rows.stream().map(r -> new PermissionPolicy(RowSupport.str(r, "id"), RowSupport.str(r, "role_code"),
                RowSupport.str(r, "tool_name"), Decision.valueOf(RowSupport.str(r, "decision")),
                RowSupport.str(r, "rule_content"), RowSupport.str(r, "description"),
                RowSupport.time(r, "updated_at"))).toList();
    }

    @Override
    public PermissionPolicy savePermissionPolicy(PermissionPolicy p) {
        jdbc.update("""
                UPDATE hr_permission_policy SET decision=?, rule_content=?, description=?, updated_at=NOW() WHERE id=?
                """, p.decision().name(), p.ruleContent(), p.description(), p.id());
        if (jdbc.queryForObject("SELECT COUNT(*) FROM hr_permission_policy WHERE id=?", Integer.class, p.id()) == 0) {
            jdbc.update("""
                    INSERT INTO hr_permission_policy (id, role_code, tool_name, decision, rule_content, description, updated_at)
                    VALUES (?,?,?,?,?,?,NOW())
                    """, p.id(), p.roleCode(), p.toolName(), p.decision().name(), p.ruleContent(), p.description());
        }
        return p;
    }

    @Override
    public boolean deletePermissionPolicy(String id) {
        return jdbc.update("DELETE FROM hr_permission_policy WHERE id=?", id) > 0;
    }

    private ChatSession mapSession(Map<String, Object> r) {
        return new ChatSession(RowSupport.str(r, "id"), RowSupport.str(r, "user_id"),
                RowSupport.str(r, "agent_id"), RowSupport.str(r, "title"), RowSupport.str(r, "status"),
                RowSupport.time(r, "created_at"), RowSupport.time(r, "updated_at"));
    }

    private static String truncate(String s) {
        if (s == null) return null;
        return s.length() > 4000 ? s.substring(0, 4000) + "...[truncated]" : s;
    }
}
