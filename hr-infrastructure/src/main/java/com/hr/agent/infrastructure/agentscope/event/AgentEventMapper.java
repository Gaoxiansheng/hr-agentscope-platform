package com.hr.agent.infrastructure.agentscope.event;

import com.hr.agent.common.SseEventType;
import com.hr.agent.infrastructure.agentscope.permission.ConfirmationService;
import io.agentscope.core.event.AgentEndEvent;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.AgentStartEvent;
import io.agentscope.core.event.CustomEvent;
import io.agentscope.core.event.RequireExternalExecutionEvent;
import io.agentscope.core.event.RequireUserConfirmEvent;
import io.agentscope.core.event.SubagentExposedEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ThinkingBlockDeltaEvent;
import io.agentscope.core.event.ToolCallDeltaEvent;
import io.agentscope.core.event.ToolCallEndEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.event.ToolResultTextDeltaEvent;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 将 AgentScope 类型化 AgentEvent 映射为前后端 SSE 事件协议。
 */
@Component
public class AgentEventMapper {

    private final ConfirmationService confirmationService;

    public AgentEventMapper(ConfirmationService confirmationService) {
        this.confirmationService = confirmationService;
    }

    public record MappedEvent(SseEventType type, Map<String, Object> data) {}

    public MappedEvent map(AgentEvent event, String sessionId) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("eventType", event.getType().name());
        data.put("sessionId", sessionId);

        if (event instanceof TextBlockDeltaEvent e) {
            return new MappedEvent(SseEventType.TEXT_DELTA, with(data, "delta", e.getDelta(), "replyId", e.getReplyId()));
        }
        if (event instanceof ThinkingBlockDeltaEvent e) {
            return new MappedEvent(SseEventType.THINKING_DELTA, with(data, "delta", e.getDelta(), "replyId", e.getReplyId()));
        }
        if (event instanceof ToolCallStartEvent e) {
            return new MappedEvent(SseEventType.TOOL_START, with(data, "tool", e.getToolCallName(),
                    "toolCallId", e.getToolCallId(), "replyId", e.getReplyId()));
        }
        if (event instanceof ToolCallDeltaEvent e) {
            return new MappedEvent(SseEventType.TOOL_DELTA, with(data, "delta", e.getDelta(),
                    "toolCallId", e.getToolCallId(), "replyId", e.getReplyId()));
        }
        if (event instanceof ToolCallEndEvent e) {
            return new MappedEvent(SseEventType.TOOL_DELTA, with(data, "tool", e.getToolCallName(),
                    "toolCallId", e.getToolCallId(), "done", true));
        }
        if (event instanceof ToolResultTextDeltaEvent e) {
            return new MappedEvent(SseEventType.TOOL_RESULT, with(data, "tool", e.getToolCallName(),
                    "delta", e.getDelta(), "toolCallId", e.getToolCallId()));
        }
        if (event instanceof ToolResultEndEvent e) {
            return new MappedEvent(SseEventType.TOOL_RESULT, with(data, "tool", e.getToolCallName(),
                    "toolCallId", e.getToolCallId(), "state", String.valueOf(e.getState()), "done", true));
        }
        if (event instanceof RequireUserConfirmEvent e) {
            confirmationService.register(sessionId, e);
            return new MappedEvent(SseEventType.CONFIRM_REQUIRED, with(data, "replyId", e.getReplyId(),
                    "toolCalls", e.getToolCalls(), "message", "高风险操作需要人工确认"));
        }
        if (event instanceof RequireExternalExecutionEvent e) {
            return new MappedEvent(SseEventType.EXTERNAL_EXECUTION, with(data,
                    "toolCalls", e.getToolCalls(), "message", "等待外部系统执行工具"));
        }
        if (event instanceof SubagentExposedEvent e) {
            return new MappedEvent(SseEventType.SUBAGENT_EXPOSED, with(data,
                    "subagentId", e.getSubagentId(), "agentId", e.getAgentId(), "label", e.getLabel()));
        }
        if (event instanceof AgentStartEvent e) {
            return new MappedEvent(SseEventType.AGENT_START, with(data, "name", e.getName(), "role", e.getRole()));
        }
        if (event instanceof AgentEndEvent e) {
            return new MappedEvent(SseEventType.AGENT_END, with(data, "replyId", e.getReplyId()));
        }
        if (event instanceof AgentResultEvent e) {
            return new MappedEvent(SseEventType.AGENT_RESULT, with(data, "result", e.getResult().getTextContent()));
        }
        if (event instanceof CustomEvent e) {
            return mapCustom(e, data);
        }
        return new MappedEvent(SseEventType.AUDIT_EVENT, data);
    }

    /** GraphAgent / LoopAgent 的编排自定义事件（graph.* / loop.*）映射为类型化 SSE 事件。 */
    private MappedEvent mapCustom(CustomEvent e, Map<String, Object> base) {
        String name = e.getName() == null ? "" : e.getName();
        Map<String, Object> data = new LinkedHashMap<>(base);
        if (e.getValue() != null) data.putAll(e.getValue());
        data.put("name", name);
        return switch (name) {
            case "graph.start" -> new MappedEvent(SseEventType.GRAPH_START, data);
            case "graph.node_start" -> {
                data.put("status", "START");
                yield new MappedEvent(SseEventType.GRAPH_NODE, data);
            }
            case "graph.node_end" -> {
                data.put("status", "END");
                yield new MappedEvent(SseEventType.GRAPH_NODE, data);
            }
            case "graph.edge" -> new MappedEvent(SseEventType.GRAPH_EDGE, data);
            case "graph.tool" -> new MappedEvent(SseEventType.GRAPH_TOOL, data);
            case "graph.end" -> new MappedEvent(SseEventType.GRAPH_END, data);
            case "graph.error", "loop.error" -> new MappedEvent(SseEventType.ERROR, data);
            case "loop.start" -> new MappedEvent(SseEventType.LOOP_START, data);
            case "loop.iteration_start" -> {
                data.put("status", "START");
                yield new MappedEvent(SseEventType.LOOP_ITERATION, data);
            }
            case "loop.step_start" -> {
                data.put("status", "START");
                yield new MappedEvent(SseEventType.LOOP_STEP, data);
            }
            case "loop.step_end" -> {
                data.put("status", "END");
                yield new MappedEvent(SseEventType.LOOP_STEP, data);
            }
            case "loop.evaluate" -> new MappedEvent(SseEventType.LOOP_EVALUATE, data);
            case "loop.retry" -> {
                data.put("retry", true);
                yield new MappedEvent(SseEventType.LOOP_EVALUATE, data);
            }
            case "loop.end" -> new MappedEvent(SseEventType.LOOP_END, data);
            default -> new MappedEvent(SseEventType.AUDIT_EVENT, data);
        };
    }

    private static Map<String, Object> with(Map<String, Object> base, Object... kv) {
        for (int i = 0; i + 1 < kv.length; i += 2) {
            if (kv[i + 1] != null) base.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return base;
    }
}
