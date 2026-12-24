package com.hr.agent.application.agent;

import com.hr.agent.common.BizException;
import com.hr.agent.common.HrUserContext;
import com.hr.agent.common.SseEventType;
import com.hr.agent.domain.agent.AgentDomainModels.AgentGovernanceRepository;
import com.hr.agent.domain.agent.AgentDomainModels.AgentRuntimeInfo;
import com.hr.agent.domain.agent.AgentDomainModels.ChatSession;
import com.hr.agent.infrastructure.agentscope.config.AgentFactory;
import com.hr.agent.infrastructure.agentscope.config.AgentScopeProperties;
import com.hr.agent.infrastructure.agentscope.event.AgentEventMapper;
import com.hr.agent.infrastructure.agentscope.gateway.AgentGateway;
import com.hr.agent.infrastructure.agentscope.mcp.McpRegistry;
import com.hr.agent.infrastructure.agentscope.memory.AgentRuntimeConfig;
import com.hr.agent.infrastructure.agentscope.orchestration.OrchestrationFactory;
import com.hr.agent.infrastructure.agentscope.permission.ConfirmationService;
import com.hr.agent.infrastructure.persistence.Ids;
import com.hr.agent.infrastructure.rag.HrKnowledgeBase;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ConfirmResult;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.UserMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Agent 对话应用服务：统一封装 Gateway / HarnessAgent / ReActAgent 三种入口，
 * 输出前端可消费的 SSE 事件流，并承接 HITL 权限确认恢复与会话管理。
 */
@Service
public class AgentChatService {

    private static final Logger log = LoggerFactory.getLogger(AgentChatService.class);

    private final AgentGateway gateway;
    private final AgentFactory factory;
    private final AgentRuntimeConfig runtimeConfig;
    private final AgentEventMapper eventMapper;
    private final ConfirmationService confirmationService;
    private final AgentGovernanceRepository governanceRepository;
    private final HrKnowledgeBase knowledgeBase;
    private final McpRegistry mcpRegistry;
    private final AgentScopeProperties properties;
    private final OrchestrationFactory orchestrationFactory;
    /** 会话 -> 对话模式（gateway / harness / react / graph / loop），用于 HITL 审批后按原模式恢复执行。 */
    private final Map<String, String> sessionModes = new ConcurrentHashMap<>();
    /** 会话 -> Gateway Agent ID，用于 HITL 审批后通过同一路由恢复执行。 */
    private final Map<String, String> sessionAgents = new ConcurrentHashMap<>();

    public AgentChatService(AgentGateway gateway, AgentFactory factory, AgentRuntimeConfig runtimeConfig,
                            AgentEventMapper eventMapper, ConfirmationService confirmationService,
                            AgentGovernanceRepository governanceRepository, HrKnowledgeBase knowledgeBase,
                            McpRegistry mcpRegistry, AgentScopeProperties properties,
                            OrchestrationFactory orchestrationFactory) {
        this.gateway = gateway;
        this.factory = factory;
        this.runtimeConfig = runtimeConfig;
        this.eventMapper = eventMapper;
        this.confirmationService = confirmationService;
        this.governanceRepository = governanceRepository;
        this.knowledgeBase = knowledgeBase;
        this.mcpRegistry = mcpRegistry;
        this.properties = properties;
        this.orchestrationFactory = orchestrationFactory;
    }

    /** @param mode gateway | harness | react | graph | loop */
    public Flux<Map<String, Object>> stream(String mode, String agentId, String sessionId,
                                            HrUserContext user, String message) {
        String effectiveSession = (sessionId == null || sessionId.isBlank()) ? Ids.next("S") : sessionId;
        String effectiveAgent = (agentId == null || agentId.isBlank()) ? AgentFactory.ORCHESTRATOR : agentId;
        String effectiveMode = (mode == null || mode.isBlank()) ? "gateway" : mode.toLowerCase();
        sessionModes.put(effectiveSession, effectiveMode);
        sessionAgents.put(effectiveSession, effectiveAgent);
        saveSession(effectiveSession, user, effectiveAgent, message);

        RuntimeContext rc = RuntimeContext.builder()
                .userId(user.userId())
                .sessionId(effectiveSession)
                .put(HrUserContext.class, user)
                .put("hr_mode", effectiveMode)
                .build();

        Flux<AgentEvent> events = switch (effectiveMode) {
            case "react" -> factory.buildReactAgent().streamEvents(new UserMessage(message), rc);
            case "harness" -> factory.buildOrchestrator().streamEvents(new UserMessage(message), rc);
            case "graph" -> orchestrationFactory.graphAgent().streamEvents(new UserMessage(message), rc);
            case "loop" -> orchestrationFactory.loopAgent().streamEvents(new UserMessage(message), rc);
            default -> gateway.stream(effectiveAgent, effectiveSession, user.userId(), rc, message);
        };

        return Flux.concat(
                        Flux.just(event(SseEventType.ROUTE, Map.of(
                                "mode", effectiveMode, "agentId", effectiveAgent,
                                "sessionId", effectiveSession, "model", factory.modelLabel()))),
                        events.map(e -> {
                            AgentEventMapper.MappedEvent mapped = eventMapper.map(e, effectiveSession);
                            return event(mapped.type(), mapped.data());
                        })
                                .onErrorResume(ex -> {
                                    log.warn("[Chat] 执行异常 session={}: {}", effectiveSession, ex.getMessage());
                                    return Flux.just(event(SseEventType.ERROR,
                                            Map.of("message", ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage())));
                                }))
                .concatWith(Flux.just(event(SseEventType.DONE, Map.of("sessionId", effectiveSession))));
    }

    /** 人工确认后恢复 AgentScope 执行（Msg.METADATA_CONFIRM_RESULTS）。 */
    public reactor.core.publisher.Mono<Map<String, Object>> confirm(String sessionId, String replyId,
                                                                    boolean approved, HrUserContext user) {
        if (sessionId == null || sessionId.isBlank()) {
            return reactor.core.publisher.Mono.error(BizException.badRequest("缺少 sessionId，无法恢复执行"));
        }
        ConfirmationService.PendingConfirmation pending = confirmationService.peek(sessionId);
        if (pending == null) {
            return reactor.core.publisher.Mono.error(
                    BizException.conflict("没有待确认的高风险操作（可能已处理或已失效），请重新发起请求"));
        }
        if (replyId != null && !replyId.isBlank() && pending.replyId() != null
                && !replyId.equals(pending.replyId())) {
            return reactor.core.publisher.Mono.error(
                    BizException.conflict("确认标识已失效（对话可能已更新），请重新发起请求"));
        }
        List<ConfirmResult> results = new ArrayList<>();
        for (var toolCall : pending.toolCalls()) {
            confirmationService.recordDecision(sessionId, pending.replyId(), toolCall.getName(), approved);
            if (approved) {
                // Gateway 内部会话键为 gw-*，工具执行时拿不到原始 sessionId，这里补一份用户维度的一次性批准
                confirmationService.recordUserApproval(user.userId(), toolCall.getName());
            }
            results.add(new ConfirmResult(approved, toolCall, List.of()));
        }
        String mode = sessionModes.getOrDefault(sessionId, "harness");
        UserMessage resumeMsg = UserMessage.builder()
                .metadata(Map.of(Msg.METADATA_CONFIRM_RESULTS, results))
                .textContent(approved ? "用户已批准上述高风险操作，请继续执行。" : "用户拒绝了上述高风险操作，请终止并说明原因。")
                .build();
        RuntimeContext rc = RuntimeContext.builder()
                .userId(user.userId())
                .sessionId(sessionId)
                .put(HrUserContext.class, user)
                .put("hr_mode", mode)
                .build();
        return reactor.core.publisher.Mono.fromCallable(() -> {
                    var reply = "react".equalsIgnoreCase(mode)
                            ? factory.buildReactAgent().call(List.of(resumeMsg), rc).block()
                            : "gateway".equalsIgnoreCase(mode)
                                ? gateway.send(sessionAgents.getOrDefault(sessionId, AgentFactory.ORCHESTRATOR),
                                        sessionId, user.userId(), rc, List.of(resumeMsg)).block()
                                : factory.buildOrchestrator().call(List.of(resumeMsg), rc).block();
                    String text = reply == null || reply.getTextContent() == null ? "" : reply.getTextContent();
                    return Map.<String, Object>of("ok", true, "approved", approved, "reply", text);
                })
                .subscribeOn(reactor.core.scheduler.Schedulers.boundedElastic())
                .doFinally(sig -> {
                    confirmationService.clearDecisions(sessionId);
                    confirmationService.clearUserApprovals(user.userId());
                })
                .onErrorMap(ex -> !(ex instanceof BizException), ex -> BizException.badRequest(
                        "恢复执行失败：" + (ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage())));
    }

    public void interrupt(String sessionId, HrUserContext user) {
        factory.buildOrchestrator().interrupt(user.userId(), sessionId);
    }

    public List<ChatSession> sessions(HrUserContext user) {
        return governanceRepository.findSessions(user.userId());
    }

    public void deleteSession(String sessionId) {
        governanceRepository.deleteSession(sessionId);
        confirmationService.clear(sessionId);
    }

    public ConfirmationService.PendingConfirmation pendingConfirm(String sessionId) {
        return confirmationService.peek(sessionId);
    }

    public List<AgentRuntimeInfo> runtimeInfo() {
        String model = factory.modelLabel();
        return List.of(
                new AgentRuntimeInfo(AgentFactory.ORCHESTRATOR, "人事总控 HarnessAgent", "HarnessAgent",
                        model, true, true, true, true, true, true, true, true,
                        "完整 Harness：Workspace/双层记忆/压缩/Skill/子Agent/PlanMode/Gateway"),
                new AgentRuntimeInfo(AgentFactory.REACT_ANALYST, "人事分析 ReActAgent", "ReActAgent",
                        model, true, false, false, true, true, true, false, false,
                        "裸 ReAct 推理内核 + Agentic RAG + 状态持久化 + 权限中间件"),
                new AgentRuntimeInfo(AgentFactory.ROSTER_CLERK, "花名册专员", "HarnessAgent(Gateway)",
                        model, true, true, true, false, false, false, false, true,
                        "Gateway 路由角色：花名册增删改查与入转调离"),
                new AgentRuntimeInfo(AgentFactory.POLICY_ADVISOR, "制度顾问", "HarnessAgent(Gateway)",
                        model, true, true, true, true, false, false, false, true,
                        "Gateway 路由角色：制度 RAG 问答"),
                new AgentRuntimeInfo(AgentFactory.COMPLIANCE_AUDITOR, "合规审计员", "HarnessAgent(Gateway)",
                        model, true, true, true, false, false, false, false, true,
                        "Gateway 路由角色：权限与异动审计"),
                new AgentRuntimeInfo(OrchestrationFactory.GRAPH_AGENT, "人事条件路由 GraphAgent", "GraphAgent(AgentBase)",
                        model, true, false, false, true, false, false, true, false,
                        "有向图编排：意图路由节点 → 工具节点/HarnessAgent 节点 → 汇聚渲染，条件边 + 共享状态 + 环路上限"),
                new AgentRuntimeInfo(OrchestrationFactory.LOOP_AGENT, "答复质量门禁 LoopAgent", "LoopAgent(AgentBase)",
                        model, true, false, false, true, false, false, true, false,
                        "循环编排：HarnessAgent 草稿 → 质量门禁评分 → 定向修订 → 复评，直至通过或达到最大轮次"));
    }

    public Map<String, Object> platformStatus() {
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("agents", runtimeInfo());
        status.put("gateway", gateway.agentsInfo());
        status.put("orchestration", orchestrationFactory.topology());
        status.put("stateStore", runtimeConfig.stateStoreName());
        status.put("memory", Map.of(
                "layers", "memory/YYYY-MM-DD.md -> MEMORY.md",
                "flushMinutes", properties.agentscope().memory().flushMinutes(),
                "compactionTriggerMessages", properties.agentscope().compaction().triggerMessages(),
                "keepMessages", properties.agentscope().compaction().keepMessages(),
                "evictionMaxResultChars", properties.agentscope().toolResultEviction().maxResultChars()));
        status.put("rag", knowledgeBase.status());
        status.put("mcp", mcpRegistry.status());
        status.put("workspace", properties.workspace().path());
        status.put("model", factory.modelLabel());
        return status;
    }

    private void saveSession(String sessionId, HrUserContext user, String agentId, String message) {
        String title = message.length() > 40 ? message.substring(0, 40) + "..." : message;
        ChatSession existing = governanceRepository.findSession(sessionId);
        LocalDateTime now = LocalDateTime.now();
        governanceRepository.saveSession(existing == null
                ? new ChatSession(sessionId, user.userId(), agentId, title, "ACTIVE", now, now)
                : new ChatSession(sessionId, user.userId(), agentId, existing.title(), "ACTIVE",
                        existing.createdAt(), now));
    }

    private static Map<String, Object> event(SseEventType type, Map<String, Object> data) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", type.name());
        payload.put("data", data);
        payload.put("timestamp", System.currentTimeMillis());
        return payload;
    }
}
