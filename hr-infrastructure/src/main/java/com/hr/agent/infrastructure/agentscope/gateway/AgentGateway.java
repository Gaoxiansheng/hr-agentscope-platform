package com.hr.agent.infrastructure.agentscope.gateway;

import com.hr.agent.infrastructure.agentscope.config.AgentFactory;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.gateway.GatewayBootstrap;
import io.agentscope.harness.agent.gateway.channel.chatui.ChatUiChannel;
import io.agentscope.harness.agent.gateway.channel.chatui.SendOptions;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Agent Gateway：基于 GatewayBootstrap + ChatUiChannel 统一承载
 * 多 Agent 路由、会话管理、per-session 并发排队、子 Agent 暴露与 SSE 事件流。
 */
@Component
public class AgentGateway {

    private static final Logger log = LoggerFactory.getLogger(AgentGateway.class);
    private final AgentFactory factory;
    private GatewayBootstrap bootstrap;
    private ChatUiChannel chatUiChannel;

    public AgentGateway(AgentFactory factory) {
        this.factory = factory;
    }

    @PostConstruct
    public void start() {
        HarnessAgent orchestrator = factory.buildOrchestrator();
        HarnessAgent rosterClerk = factory.buildRoleAgent(AgentFactory.ROSTER_CLERK,
                "花名册专员：人员增删改查与入转调离",
                "你是花名册专员，基于 hr_* 工具完成人员查询、入职、转正、调岗、离职与统计。");
        HarnessAgent policyAdvisor = factory.buildRoleAgent(AgentFactory.POLICY_ADVISOR,
                "制度顾问：人事制度 RAG 问答",
                "你是人事制度顾问，优先调用 hr_policy_retrieve 检索制度原文并注明出处。");
        HarnessAgent auditor = factory.buildRoleAgent(AgentFactory.COMPLIANCE_AUDITOR,
                "合规审计员：权限与异动审计",
                "你是只读合规审计员，基于 hr_audit_query 与 hr_employment_history 输出审计结论。");

        this.bootstrap = GatewayBootstrap.builder()
                .agent(AgentFactory.ORCHESTRATOR, orchestrator)
                .agent(AgentFactory.ROSTER_CLERK, rosterClerk)
                .agent(AgentFactory.POLICY_ADVISOR, policyAdvisor)
                .agent(AgentFactory.COMPLIANCE_AUDITOR, auditor)
                .mainAgent(AgentFactory.ORCHESTRATOR)
                .runtimeContextResolver(req -> req.callerContext())
                .build()
                .start();
        this.chatUiChannel = bootstrap.chatUiChannel();
        log.info("[Gateway] 已启动，注册 Agent: {}", bootstrap.agents().keySet());
    }

    public Flux<AgentEvent> stream(String agentId, String sessionId, String userId,
                                   io.agentscope.core.agent.RuntimeContext runtimeContext, String message) {
        String target = (agentId == null || agentId.isBlank()) ? bootstrap.mainAgentId() : agentId;
        SendOptions options = new SendOptions(userId, sessionId, target, runtimeContext);
        return chatUiChannel.sendStream(options, message);
    }

    /**
     * 通过 Gateway 同一会话上下文恢复执行（用于 HITL 人工确认后的继续执行，
     * 保持与首次对话一致的 agent 路由与会话状态）。
     */
    public Mono<Msg> send(String agentId, String sessionId, String userId,
                          RuntimeContext runtimeContext, List<Msg> messages) {
        String target = (agentId == null || agentId.isBlank()) ? bootstrap.mainAgentId() : agentId;
        SendOptions options = new SendOptions(userId, sessionId, target, runtimeContext);
        return chatUiChannel.send(options, messages);
    }

    public Flux<AgentEvent> streamToSubagent(String subagentId, String message) {
        return chatUiChannel.sendToSubagentStream(subagentId, message);
    }

    public Map<String, Object> agentsInfo() {
        Map<String, Object> result = new LinkedHashMap<>();
        bootstrap.agents().forEach((id, agent) -> result.put(id, Map.of(
                "name", agent.getName(),
                "description", agent.getDescription() == null ? "" : agent.getDescription(),
                "main", id.equals(bootstrap.mainAgentId()))));
        return result;
    }

    public GatewayBootstrap bootstrap() {
        return bootstrap;
    }

    @PreDestroy
    public void stop() {
        if (bootstrap != null) {
            bootstrap.stop();
            log.info("[Gateway] 已停止");
        }
    }
}
