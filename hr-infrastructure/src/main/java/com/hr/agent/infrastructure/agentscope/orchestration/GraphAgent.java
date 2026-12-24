package com.hr.agent.infrastructure.agentscope.orchestration;

import io.agentscope.core.agent.AgentBase;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.CustomEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.interruption.InterruptContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * 图编排智能体（GraphAgent）：以「节点 + 条件边」的有向图组织工具节点与子智能体节点，
 * 共享一份图状态（GraphContext）按条件路由执行，支持分支、汇聚、环路上限与中断。
 *
 * <p>继承 AgentScope {@link AgentBase}，与 ReActAgent / HarnessAgent 同属 Agent 抽象；
 * 通过 {@link #streamEvents(List, RuntimeContext)} 输出图生命周期事件：
 * graph.start → graph.node_start → （节点内部事件）→ graph.node_end → graph.edge → … → graph.end。</p>
 */
public class GraphAgent extends AgentBase {

    /** 图终止节点标识：边指向该节点表示流程结束。 */
    public static final String END = "__END__";

    @FunctionalInterface
    public interface NodeAction {
        Flux<AgentEvent> execute(GraphContext ctx);
    }

    /** 图节点：id + 展示名 + 类型（router / tool / agent / render …）+ 节点执行逻辑。 */
    public record Node(String id, String label, String type, String description, NodeAction action) {}

    /** 条件边：from → to，condition 为 true 时可选；同一 from 的多条边按声明顺序匹配第一条。 */
    public record Edge(String from, String to, String label, Predicate<Map<String, Object>> condition) {
        public static Edge of(String from, String to) {
            return new Edge(from, to, "", state -> true);
        }

        public static Edge of(String from, String to, String label) {
            return new Edge(from, to, label, state -> true);
        }

        public static Edge when(String from, String to, String label, Predicate<Map<String, Object>> condition) {
            return new Edge(from, to, label, condition);
        }
    }

    /** 一次图执行的共享状态上下文。 */
    public static final class GraphContext {
        private final String task;
        private final RuntimeContext runtimeContext;
        private final Map<String, Object> state = new LinkedHashMap<>();

        GraphContext(String task, RuntimeContext runtimeContext) {
            this.task = task;
            this.runtimeContext = runtimeContext;
            this.state.put("task", task);
        }

        public String task() {
            return task;
        }

        public RuntimeContext runtimeContext() {
            return runtimeContext;
        }

        public Map<String, Object> state() {
            return state;
        }

        public GraphContext put(String key, Object value) {
            state.put(key, value);
            return this;
        }

        public Object get(String key) {
            return state.get(key);
        }

        public String text(String key) {
            Object v = state.get(key);
            return v == null ? "" : String.valueOf(v);
        }

        public boolean has(String key) {
            return state.containsKey(key) && state.get(key) != null;
        }

        /** 某节点产出的可见文本（引擎在节点结束时自动写入）。 */
        public String nodeOutput(String nodeId) {
            return text(outputKey(nodeId));
        }

        static String outputKey(String nodeId) {
            return "output:" + nodeId;
        }
    }

    private final String entry;
    private final Map<String, Node> nodes;
    private final List<Edge> edges;
    private final int maxSteps;

    private GraphAgent(String name, String description, String entry,
                       Map<String, Node> nodes, List<Edge> edges, int maxSteps) {
        super(name, description);
        this.entry = entry;
        this.nodes = Collections.unmodifiableMap(new LinkedHashMap<>(nodes));
        this.edges = List.copyOf(edges);
        this.maxSteps = maxSteps;
        // 校验：入口与所有边目标必须存在（或为 END）
        if (!this.nodes.containsKey(entry)) {
            throw new IllegalArgumentException("GraphAgent 入口节点未定义: " + entry);
        }
        for (Edge e : this.edges) {
            if (!this.nodes.containsKey(e.from())) {
                throw new IllegalArgumentException("GraphAgent 边起点未定义: " + e.from());
            }
            if (!END.equals(e.to()) && !this.nodes.containsKey(e.to())) {
                throw new IllegalArgumentException("GraphAgent 边终点未定义: " + e.to());
            }
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    /** 图定义快照（用于前端/状态接口展示拓扑）。 */
    public Map<String, Object> topology() {
        List<Map<String, Object>> nodeList = new ArrayList<>();
        for (Node n : nodes.values()) {
            nodeList.add(Map.of("id", n.id(), "label", n.label(), "type", n.type(),
                    "description", n.description() == null ? "" : n.description(), "entry", n.id().equals(entry)));
        }
        List<Map<String, Object>> edgeList = new ArrayList<>();
        for (Edge e : edges) {
            edgeList.add(Map.of("from", e.from(), "to", e.to(), "label", e.label() == null ? "" : e.label()));
        }
        return Map.of("name", getName(), "entry", entry, "maxSteps", maxSteps,
                "nodes", nodeList, "edges", edgeList);
    }

    public Flux<AgentEvent> streamEvents(Msg msg, RuntimeContext runtimeContext) {
        return streamEvents(List.of(msg), runtimeContext);
    }

    public Flux<AgentEvent> streamEvents(String task, RuntimeContext runtimeContext) {
        return streamEvents(List.of(Msg.builder().role(MsgRole.USER).textContent(task).build()), runtimeContext);
    }

    public Flux<AgentEvent> streamEvents(List<Msg> messages, RuntimeContext runtimeContext) {
        String task = extractTask(messages);
        RuntimeContext rc = runtimeContext == null ? RuntimeContext.empty() : runtimeContext;
        return Flux.defer(() -> {
            resetInterruptFlag();
            GraphContext ctx = new GraphContext(task, rc);
            Trace trace = new Trace();
            return Flux.concat(
                    Flux.just(custom("graph.start", kv(
                            "name", getName(), "entry", entry, "task", task))),
                    runNode(entry, ctx, trace, 1),
                    Flux.defer(() -> {
                        boolean interrupted = isInterrupted();
                        Map<String, Object> end = kv("name", getName(),
                                "status", interrupted ? "INTERRUPTED" : "SUCCESS",
                                "steps", trace.steps, "path", String.join(" → ", trace.path));
                        return Flux.just(custom("graph.end", end));
                    }));
        });
    }

    private static final class Trace {
        final List<String> path = new ArrayList<>();
        int steps;
    }

    private Flux<AgentEvent> runNode(String nodeId, GraphContext ctx, Trace trace, int step) {
        if (nodeId == null || END.equals(nodeId)) return Flux.empty();
        if (isInterrupted()) return Flux.empty();
        Node node = nodes.get(nodeId);
        if (node == null) {
            return Flux.just(custom("graph.error", kv("nodeId", nodeId, "message", "节点未定义: " + nodeId)));
        }
        if (step > maxSteps) {
            return Flux.just(custom("graph.error", kv("nodeId", nodeId,
                    "message", "超过图最大步数 " + maxSteps + "，已终止（可能存在环路）")));
        }
        trace.steps = step;
        trace.path.add(nodeId);
        long start = System.currentTimeMillis();
        StringBuilder visible = new StringBuilder();

        Flux<AgentEvent> nodeFlux = Flux.defer(() -> node.action().execute(ctx))
                .doOnNext(ev -> {
                    if (ev instanceof TextBlockDeltaEvent d && d.getDelta() != null) {
                        visible.append(d.getDelta());
                    }
                })
                .onErrorResume(ex -> Flux.just(custom("graph.error", kv("nodeId", nodeId,
                        "message", ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage()))));

        return Flux.concat(
                Flux.just(custom("graph.node_start", kv(
                        "nodeId", nodeId, "label", node.label(), "type", node.type(),
                        "description", node.description() == null ? "" : node.description(),
                        "step", step, "path", String.join(" → ", trace.path)))),
                nodeFlux,
                Flux.defer(() -> {
                    String output = visible.toString();
                    ctx.put(GraphContext.outputKey(nodeId), output);
                    long elapsed = System.currentTimeMillis() - start;
                    Map<String, Object> done = kv("nodeId", nodeId, "label", node.label(),
                            "type", node.type(), "status", "SUCCESS", "elapsedMs", elapsed,
                            "outputLength", output.length());
                    Edge next = selectEdge(nodeId, ctx.state());
                    Flux<AgentEvent> tail = Flux.just(custom("graph.node_end", done));
                    if (next == null) {
                        return tail;
                    }
                    Flux<AgentEvent> edgeEvent = Flux.just(custom("graph.edge", kv(
                            "from", nodeId, "to", next.to(), "label", next.label() == null ? "" : next.label())));
                    return Flux.concat(tail, edgeEvent, runNode(next.to(), ctx, trace, step + 1));
                }));
    }

    private Edge selectEdge(String nodeId, Map<String, Object> state) {
        Map<String, Object> frozen = Collections.unmodifiableMap(state);
        for (Edge e : edges) {
            if (e.from().equals(nodeId) && e.condition().test(frozen)) return e;
        }
        return null;
    }

    private boolean isInterrupted() {
        java.util.concurrent.atomic.AtomicBoolean flag = getInterruptFlag();
        return flag != null && flag.get();
    }

    @Override
    protected Mono<Msg> doCall(List<Msg> msgs) {
        return streamEvents(msgs, RuntimeContext.empty())
                .filter(e -> e instanceof TextBlockDeltaEvent)
                .map(e -> ((TextBlockDeltaEvent) e).getDelta() == null ? "" : ((TextBlockDeltaEvent) e).getDelta())
                .collect(StringBuilder::new, StringBuilder::append)
                .map(sb -> Msg.builder().name(getName()).role(MsgRole.ASSISTANT)
                        .textContent(sb.toString()).build());
    }

    @Override
    protected Mono<Msg> handleInterrupt(InterruptContext context, Msg... messages) {
        return Mono.just(Msg.builder().name(getName()).role(MsgRole.ASSISTANT)
                .textContent("GraphAgent 执行已被中断。").build());
    }

    private static String extractTask(List<Msg> messages) {
        if (messages == null) return "";
        for (int i = messages.size() - 1; i >= 0; i--) {
            Msg m = messages.get(i);
            if (m != null && m.getTextContent() != null && !m.getTextContent().isBlank()) {
                return m.getTextContent();
            }
        }
        return "";
    }

    /** 构造 CustomEvent：graph.* 命名空间由 AgentEventMapper 映射为 GRAPH_* SSE 事件。 */
    public static CustomEvent custom(String name, Map<String, Object> value) {
        return new CustomEvent(name, value);
    }

    /** 构造 TextBlockDeltaEvent（供节点输出文本用）。 */
    public static TextBlockDeltaEvent textDelta(String replyId, String delta) {
        return new TextBlockDeltaEvent(replyId, "blk_" + UUID.randomUUID().toString().substring(0, 8), delta);
    }

    private static Map<String, Object> kv(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            map.put(String.valueOf(pairs[i]), pairs[i + 1] == null ? "" : pairs[i + 1]);
        }
        return map;
    }

    public static final class Builder {
        private String name = "graph-agent";
        private String description = "图编排智能体";
        private String entry;
        private final Map<String, Node> nodes = new LinkedHashMap<>();
        private final List<Edge> edges = new ArrayList<>();
        private int maxSteps = 16;

        public Builder name(String name) {
            this.name = name;
            return this;
        }

        public Builder description(String description) {
            this.description = description;
            return this;
        }

        public Builder entry(String entry) {
            this.entry = entry;
            return this;
        }

        public Builder maxSteps(int maxSteps) {
            this.maxSteps = maxSteps;
            return this;
        }

        public Builder node(String id, String label, String type, String description, NodeAction action) {
            this.nodes.put(id, new Node(id, label, type, description, action));
            return this;
        }

        public Builder edge(Edge edge) {
            this.edges.add(edge);
            return this;
        }

        public Builder edge(String from, String to) {
            return edge(Edge.of(from, to));
        }

        public Builder edge(String from, String to, String label) {
            return edge(Edge.of(from, to, label));
        }

        public GraphAgent build() {
            if (entry == null || entry.isBlank()) {
                entry = nodes.keySet().stream().findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("GraphAgent 至少需要一个节点"));
            }
            return new GraphAgent(name, description, entry, nodes, edges, maxSteps);
        }
    }
}
