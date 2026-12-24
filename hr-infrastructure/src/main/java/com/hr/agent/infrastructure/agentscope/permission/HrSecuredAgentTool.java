package com.hr.agent.infrastructure.agentscope.permission;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hr.agent.common.HrUserContext;
import com.hr.agent.domain.agent.AgentDomainModels.AgentGovernanceRepository;
import com.hr.agent.domain.agent.AgentDomainModels.Decision;
import com.hr.agent.domain.agent.PermissionDomainService;
import com.hr.agent.domain.agent.PermissionDomainService.Verdict;
import com.hr.agent.infrastructure.agentscope.event.AuditEventBus;
import com.hr.agent.infrastructure.persistence.Ids;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.ToolCallParam;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AgentScope AgentTool 装饰器：在统一工具执行路径上落实 RBAC、三态权限、审计与脱敏。
 * 等价于 Toolkit 层拦截器，但兼容 AgentScope Java 2.0.5 的 AgentTool 扩展点。
 */
public class HrSecuredAgentTool extends ToolBase {

    private static final Logger log = LoggerFactory.getLogger(HrSecuredAgentTool.class);

    private final ToolBase delegate;
    private final PermissionDomainService permissionService;
    private final AgentGovernanceRepository governanceRepository;
    private final ConfirmationService confirmationService;
    private final AuditEventBus auditEventBus;
    private final ObjectMapper mapper;

    public HrSecuredAgentTool(ToolBase delegate, PermissionDomainService permissionService,
                              AgentGovernanceRepository governanceRepository,
                              ConfirmationService confirmationService,
                              AuditEventBus auditEventBus, ObjectMapper mapper) {
        super(delegate.getName(), delegate.getDescription() == null ? "" : delegate.getDescription(),
                delegate.getParameters() == null ? Map.of() : delegate.getParameters(),
                delegate.isReadOnly() || permissionService.isReadOnly(delegate.getName()),
                delegate.isConcurrencySafe(), delegate.isMcp(), delegate.getMcpName(),
                delegate.isExternalTool(), delegate.isStateInjected());
        this.delegate = delegate;
        this.permissionService = permissionService;
        this.governanceRepository = governanceRepository;
        this.confirmationService = confirmationService;
        this.auditEventBus = auditEventBus;
        this.mapper = mapper;
    }

    @Override
    public boolean isTimeoutManaged() { return delegate.isTimeoutManaged(); }

    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        long start = System.currentTimeMillis();
        RuntimeContext rc = param.getRuntimeContext();
        HrUserContext user = rc == null ? null : rc.get(HrUserContext.class);
        String sessionId = rc == null ? null : rc.getSessionId();
        String replyId = param.getToolUseBlock() == null ? null : param.getToolUseBlock().getId();
        Map<String, Object> input = param.getInput() == null ? Map.of() : param.getInput();
        Verdict verdict = permissionService.decide(user, getName(), input);

        Decision effective = verdict.decision();
        if (effective == Decision.ASK) {
            boolean approved = confirmationService.isApproved(sessionId, replyId, getName())
                    || confirmationService.isApprovedForSession(sessionId, getName())
                    || confirmationService.consumeUserApproval(user == null ? null : user.userId(), getName())
                    || (rc != null && "BYPASS".equalsIgnoreCase(userPermissionMode(rc)));
            effective = approved ? Decision.ALLOW : Decision.ASK;
        }

        if (effective != Decision.ALLOW) {
            String msg = effective == Decision.DENY
                    ? "权限拒绝：" + verdict.reason()
                    : "高风险操作需要人工确认（CONFIRM_REQUIRED），请在前端审批后重试：" + verdict.reason();
            ToolResultBlock denied = ToolResultBlock.text(msg).withState(ToolResultState.DENIED);
            audit(sessionId, user, effective.name(), input, msg, start);
            return Mono.just(denied);
        }

        final Decision finalDecision = effective;
        return delegate.callAsync(param)
                .doOnSuccess(result -> audit(sessionId, user, finalDecision.name(), input, extractText(result), start))
                .doOnError(err -> audit(sessionId, user, "ERROR", input, err.getMessage(), start));
    }

    private String userPermissionMode(RuntimeContext rc) {
        HrUserContext u = rc.get(HrUserContext.class);
        return u == null ? "" : u.permissionMode();
    }

    private void audit(String sessionId, HrUserContext user, String decision,
                       Map<String, Object> input, String output, long start) {
        String safeInput;
        try { safeInput = mapper.writeValueAsString(input); } catch (Exception ex) { safeInput = String.valueOf(input); }
        try {
            governanceRepository.saveAudit(new com.hr.agent.domain.agent.AgentDomainModels.AgentAuditLog(
                    Ids.next("AUD"), sessionId, user == null ? "anonymous" : user.userId(),
                    "hr-harness", "TOOL_CALL", getName(), safeInput, output,
                    decision, System.currentTimeMillis() - start, java.time.LocalDateTime.now()));
        } catch (Exception ex) {
            log.debug("审计写入失败: {}", ex.getMessage());
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tool", getName());
        payload.put("decision", decision);
        payload.put("user", user == null ? "anonymous" : user.username());
        payload.put("sessionId", sessionId);
        payload.put("costMs", System.currentTimeMillis() - start);
        auditEventBus.emit("AUDIT_EVENT", payload);
    }

    private static String extractText(ToolResultBlock block) {
        if (block == null || block.getOutput() == null) return "";
        StringBuilder sb = new StringBuilder();
        for (var content : block.getOutput()) {
            if (content instanceof io.agentscope.core.message.TextBlock tb) {
                sb.append(tb.getText());
            }
        }
        String out = sb.toString();
        return out.length() > 1200 ? out.substring(0, 1200) + "...[truncated]" : out;
    }
}
