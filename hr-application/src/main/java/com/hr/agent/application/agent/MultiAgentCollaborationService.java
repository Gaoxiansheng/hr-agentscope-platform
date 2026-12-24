package com.hr.agent.application.agent;

import com.hr.agent.common.HrUserContext;
import com.hr.agent.common.SseEventType;
import com.hr.agent.infrastructure.agentscope.config.AgentFactory;
import com.hr.agent.infrastructure.agentscope.event.AgentEventMapper;
import com.hr.agent.infrastructure.agentscope.gateway.AgentGateway;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 多智能体协作编排（Planner → Executor → Reviewer）：
 * 组合 ReActAgent（规划/分析）、HarnessAgent（执行/工具/Skill）与 Gateway 角色 Agent（合规复核），
 * 通过共享 RuntimeContext 与 AgentScope observe / streamEvents 实现协作与事件流式透传。
 */
@Service
public class MultiAgentCollaborationService {

    private final AgentFactory factory;
    private final AgentGateway gateway;
    private final AgentEventMapper eventMapper;

    public MultiAgentCollaborationService(AgentFactory factory, AgentGateway gateway, AgentEventMapper eventMapper) {
        this.factory = factory;
        this.gateway = gateway;
        this.eventMapper = eventMapper;
    }

    public Flux<Map<String, Object>> collaborate(String task, HrUserContext user, String sessionId) {
        RuntimeContext rc = RuntimeContext.builder()
                .userId(user.userId())
                .sessionId(sessionId)
                .put(HrUserContext.class, user)
                .put("collaboration", "planner-executor-reviewer")
                .build();

        StringBuilder plannerOutput = new StringBuilder();
        StringBuilder executorOutput = new StringBuilder();

        Flux<Map<String, Object>> planner = phase("planner", AgentFactory.REACT_ANALYST,
                factory.buildReactAgent().streamEvents(
                        "请作为人事任务规划器，简要拆解以下任务并给出执行步骤与所需工具：" + task, rc))
                .doOnNext(e -> {
                    if ("TEXT_DELTA".equals(e.get("type")) && e.get("data") instanceof Map<?, ?> d
                            && d.get("delta") != null) {
                        plannerOutput.append(d.get("delta"));
                    }
                });

        Flux<Map<String, Object>> executor = Flux.defer(() -> phase("executor", AgentFactory.ORCHESTRATOR,
                factory.buildOrchestrator().streamEvents(
                        "执行以下人事任务，参考规划：" + task + "\n\n规划要点：" + plannerOutput, rc)))
                .doOnNext(e -> {
                    if ("TEXT_DELTA".equals(e.get("type")) && e.get("data") instanceof Map<?, ?> d
                            && d.get("delta") != null) {
                        executorOutput.append(d.get("delta"));
                    }
                });

        Flux<Map<String, Object>> reviewer = Flux.defer(() -> phase("reviewer", AgentFactory.COMPLIANCE_AUDITOR,
                gateway.stream(AgentFactory.COMPLIANCE_AUDITOR, sessionId, user.userId(), rc,
                        "请从合规与权限审计角度复核以下执行结果，指出风险与整改建议：\n" + executorOutput)));

        return Flux.concat(planner, executor, reviewer)
                .concatWith(Flux.just(event(SseEventType.DONE, Map.of("sessionId", sessionId, "mode", "multi-agent"))));
    }

    private Flux<Map<String, Object>> phase(String phase, String agentId, Flux<AgentEvent> events) {
        return Flux.concat(
                Flux.just(event(SseEventType.ROUTE, Map.of("phase", phase, "agentId", agentId))),
                events.map(e -> {
                    AgentEventMapper.MappedEvent m = eventMapper.map(e, null);
                    Map<String, Object> data = new LinkedHashMap<>(m.data());
                    data.put("phase", phase);
                    data.put("agentId", agentId);
                    return event(m.type(), data);
                }));
    }

    private static Map<String, Object> event(SseEventType type, Map<String, Object> data) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", type.name());
        out.put("data", data);
        out.put("timestamp", System.currentTimeMillis());
        return out;
    }
}
