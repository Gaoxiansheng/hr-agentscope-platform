package com.hr.agent.infrastructure.agentscope.permission;

import io.agentscope.core.event.RequireUserConfirmEvent;
import io.agentscope.core.message.ToolUseBlock;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 人工确认（HITL）状态管理：缓存 AgentScope 发出的 RequireUserConfirmEvent，
 * 供前端弹窗展示并由 /api/chat/confirm 回传 ConfirmResult 后恢复执行。
 */
@Service
public class ConfirmationService {

    public record PendingConfirmation(String sessionId, String replyId,
                                      List<ToolUseBlock> toolCalls, long createdAt) {}

    private final Map<String, PendingConfirmation> pending = new ConcurrentHashMap<>();
    private final Map<String, Boolean> decisions = new ConcurrentHashMap<>();
    /** 用户+工具维度的一次性批准（兼容 Gateway 内部改写 sessionId 的场景，即 gw-* 会话键）。 */
    private final Map<String, Long> userApprovals = new ConcurrentHashMap<>();

    public void register(String sessionId, RequireUserConfirmEvent event) {
        String key = key(sessionId, event.getReplyId());
        pending.put(key, new PendingConfirmation(sessionId, event.getReplyId(),
                event.getToolCalls() == null ? List.of() : new ArrayList<>(event.getToolCalls()),
                Instant.now().toEpochMilli()));
    }

    public PendingConfirmation peek(String sessionId) {
        return pending.values().stream()
                .filter(p -> sessionId == null || sessionId.equals(p.sessionId()))
                .findFirst().orElse(null);
    }

    public void recordDecision(String sessionId, String replyId, String toolName, boolean approved) {
        decisions.put(key(sessionId, replyId) + ":" + toolName, approved);
        if (replyId != null) {
            pending.remove(key(sessionId, replyId));
        }
    }

    public boolean isApproved(String sessionId, String replyId, String toolName) {
        return Boolean.TRUE.equals(decisions.get(key(sessionId, replyId) + ":" + toolName));
    }

    /** 按会话 + 工具维度查询是否已批准（兼容 AgentScope 原生 HITL 恢复后的 toolCallId 变化）。 */
    public boolean isApprovedForSession(String sessionId, String toolName) {
        if (sessionId == null || toolName == null) return false;
        String prefix = sessionId + ":";
        String suffix = ":" + toolName;
        return decisions.entrySet().stream()
                .anyMatch(e -> Boolean.TRUE.equals(e.getValue())
                        && e.getKey().startsWith(prefix) && e.getKey().endsWith(suffix));
    }

    public void clear(String sessionId) {
        pending.keySet().removeIf(k -> k.startsWith(sessionId + ":"));
        decisions.keySet().removeIf(k -> k.startsWith(sessionId + ":"));
    }

    /** 一次审批只对当前这次恢复执行有效，执行结束后立即清理，避免同会话后续调用被永久放行。 */
    public void clearDecisions(String sessionId) {
        if (sessionId == null) return;
        decisions.keySet().removeIf(k -> k.startsWith(sessionId + ":"));
    }

    /** 记录用户维度的一次性批准（仅当会话批准，供 Gateway 内部会话键 gw-* 的恢复执行识别）。 */
    public void recordUserApproval(String userId, String toolName) {
        if (userId == null || toolName == null) return;
        userApprovals.put(userId + ":" + toolName, System.currentTimeMillis());
    }

    /** 一次性消费用户维度批准，5 分钟内有效。 */
    public boolean consumeUserApproval(String userId, String toolName) {
        if (userId == null || toolName == null) return false;
        Long ts = userApprovals.remove(userId + ":" + toolName);
        return ts != null && System.currentTimeMillis() - ts < 300_000L;
    }

    public void clearUserApprovals(String userId) {
        if (userId == null) return;
        userApprovals.keySet().removeIf(k -> k.startsWith(userId + ":"));
    }

    private static String key(String sessionId, String replyId) {
        return (sessionId == null ? "anonymous" : sessionId) + ":" + (replyId == null ? "-" : replyId);
    }
}
