package com.hr.agent.infrastructure.agentscope.event;

import com.hr.agent.common.HrUserContext;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.CustomEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ReasoningInput;
import reactor.core.publisher.Flux;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * AgentScope Middleware 四层钩子示例（onAgent / onReasoning）：
 * - 推理前注入上下文遥测事件（消息数、可用工具数、身份与权限模式）
 * - 统一记录 Agent 调用审计，无侵入扩展核心 ReAct 循环
 */
public class AuditMiddleware implements MiddlewareBase {

    private final AuditEventBus eventBus;
    private final String agentTag;

    public AuditMiddleware(AuditEventBus eventBus, String agentTag) {
        this.eventBus = eventBus;
        this.agentTag = agentTag;
    }

    @Override
    public int order() {
        return 50;
    }

    @Override
    public Flux<AgentEvent> onAgent(Agent agent, RuntimeContext ctx, AgentInput input,
                                    Function<AgentInput, Flux<AgentEvent>> next) {
        HrUserContext user = ctx == null ? null : ctx.get(HrUserContext.class);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("agent", agentTag);
        payload.put("userId", user == null ? "anonymous" : user.userId());
        payload.put("role", user == null ? "ANONYMOUS" : user.role().name());
        payload.put("permissionMode", user == null ? "DEFAULT" : user.permissionMode());
        payload.put("sessionId", ctx == null ? null : ctx.getSessionId());
        payload.put("messageCount", input.msgs() == null ? 0 : input.msgs().size());
        eventBus.emit("AGENT_START", payload);
        return next.apply(input);
    }

    @Override
    public Flux<AgentEvent> onReasoning(Agent agent, RuntimeContext ctx, ReasoningInput input,
                                        Function<ReasoningInput, Flux<AgentEvent>> next) {
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("agent", agentTag);
        stats.put("messages", input.messages() == null ? 0 : input.messages().size());
        stats.put("tools", input.tools() == null ? 0 : input.tools().size());
        stats.put("sessionId", ctx == null ? null : ctx.getSessionId());
        return Flux.concat(Flux.just(new CustomEvent("CONTEXT_STATS", stats)), next.apply(input));
    }
}
