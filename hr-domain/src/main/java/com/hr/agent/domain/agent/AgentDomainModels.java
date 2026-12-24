package com.hr.agent.domain.agent;

import java.time.LocalDateTime;

/** Agent 治理域模型：会话、审计、权限策略、运行时快照。 */
public final class AgentDomainModels {

    private AgentDomainModels() {}

    public enum Decision { ALLOW, ASK, DENY }

    public record ChatSession(String id, String userId, String agentId, String title,
                              String status, LocalDateTime createdAt, LocalDateTime updatedAt) {}

    public record AgentAuditLog(String id, String sessionId, String userId, String agentId,
                                String eventType, String toolName, String toolInput, String toolOutput,
                                String decision, long costMs, LocalDateTime createdAt) {}

    public record PermissionPolicy(String id, String roleCode, String toolName, Decision decision,
                                   String ruleContent, String description, LocalDateTime updatedAt) {}

    public record AgentRuntimeInfo(String agentId, String name, String architecture, String model,
                                   boolean streaming, boolean memoryEnabled, boolean compactionEnabled,
                                   boolean ragEnabled, boolean mcpEnabled, boolean skillEnabled,
                                   boolean subagentEnabled, boolean gatewayManaged, String description) {}

    public interface AgentGovernanceRepository {
        ChatSession saveSession(ChatSession session);
        ChatSession findSession(String sessionId);
        java.util.List<ChatSession> findSessions(String userId);
        void deleteSession(String sessionId);
        AgentAuditLog saveAudit(AgentAuditLog log);
        java.util.List<AgentAuditLog> findAudits(String sessionId, String userId, String toolName, int limit);
        java.util.List<PermissionPolicy> findPermissionPolicies(String roleCode);
        PermissionPolicy savePermissionPolicy(PermissionPolicy policy);
        boolean deletePermissionPolicy(String id);
    }
}
