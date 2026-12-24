package com.hr.agent.infrastructure.agentscope.event;

import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 平台级事件总线：把工具权限决策、Skill 编排、MCP 注册、记忆/压缩等非 AgentEvent 事件
 * 以 SSE 实时推送给前端，同时不污染 RuntimeContext。
 */
@Component
public class AuditEventBus {

    private final Sinks.Many<Map<String, Object>> sink = Sinks.many().multicast().onBackpressureBuffer(1024, false);

    public void emit(String type, Map<String, Object> payload) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", type);
        event.put("timestamp", System.currentTimeMillis());
        event.put("data", payload);
        sink.tryEmitNext(event);
    }

    public Flux<Map<String, Object>> stream() {
        return sink.asFlux();
    }
}
