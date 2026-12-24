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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * 循环编排智能体（LoopAgent）：每一轮按顺序执行步骤（草稿生成 / 定向修订 …），
 * 轮末由评估器（质量门禁）打分并决定是否继续，直到通过、达到最大轮次或被中断。
 *
 * <p>继承 AgentScope {@link AgentBase}，与 ReActAgent / HarnessAgent / GraphAgent 同属 Agent 抽象；
 * 通过 {@link #streamEvents(List, RuntimeContext)} 输出循环生命周期事件：
 * loop.start → loop.iteration_start → loop.step_start/end → loop.evaluate → (loop.retry → 下一轮 | loop.end)。</p>
 */
public class LoopAgent extends AgentBase {

    @FunctionalInterface
    public interface StepAction {
        Flux<AgentEvent> execute(LoopContext ctx);
    }

    @FunctionalInterface
    public interface Evaluator {
        LoopDecision evaluate(LoopContext ctx);
    }

    /** 循环步骤：when 控制该步骤在哪些轮次执行（例如首轮生成、后续轮次修订）。 */
    public record Step(String id, String label, String type, String description,
                       Predicate<LoopContext> when, StepAction action) {
        public Step(String id, String label, String type, String description, StepAction action) {
            this(id, label, type, description, ctx -> true, action);
        }
    }

    /** 评估结果：done=true 结束循环；score 0-100；issues 为未通过项；feedback 为下一轮修订指令。 */
    public record LoopDecision(boolean done, int score, List<String> issues, String feedback) {
        public static LoopDecision pass(int score) {
            return new LoopDecision(true, score, List.of(), "");
        }

        public static LoopDecision retry(int score, List<String> issues, String feedback) {
            return new LoopDecision(false, score, issues == null ? List.of() : List.copyOf(issues),
                    feedback == null ? "" : feedback);
        }
    }

    /** 单轮评估快照（用于状态展示与最终报告）。 */
    public record IterationRecord(int iteration, boolean done, int score, List<String> issues) {}

    public static final class LoopContext {
        private final String task;
        private final RuntimeContext runtimeContext;
        private final int maxIterations;
        private final Map<String, Object> state = new LinkedHashMap<>();
        private final StringBuilder answer = new StringBuilder();
        private final List<IterationRecord> history = new ArrayList<>();
        private int iteration = 1;
        private LoopDecision lastDecision;

        LoopContext(String task, RuntimeContext runtimeContext, int maxIterations) {
            this.task = task;
            this.runtimeContext = runtimeContext;
            this.maxIterations = maxIterations;
            this.state.put("task", task);
        }

        public String task() {
            return task;
        }

        public RuntimeContext runtimeContext() {
            return runtimeContext;
        }

        public int iteration() {
            return iteration;
        }

        public int maxIterations() {
            return maxIterations;
        }

        /** 已累计的可见答复文本（含历轮修订补充内容）。 */
        public String answer() {
            return answer.toString();
        }

        public List<IterationRecord> history() {
            return List.copyOf(history);
        }

        /** 上一轮评估结果（首轮为 null），供修订步骤读取 issues。 */
        public LoopDecision previousDecision() {
            return lastDecision;
        }

        public List<String> previousIssues() {
            return lastDecision == null ? List.of() : lastDecision.issues();
        }

        public Map<String, Object> state() {
            return state;
        }

        public LoopContext put(String key, Object value) {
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

        void beginIteration(int iteration) {
            this.iteration = iteration;
        }

        void appendAnswer(String text) {
            answer.append(text);
        }

        void recordDecision(LoopDecision decision) {
            this.lastDecision = decision;
            history.add(new IterationRecord(iteration, decision.done(), decision.score(), decision.issues()));
        }
    }

    private final List<Step> steps;
    private final Evaluator evaluator;
    private final int maxIterations;

    private LoopAgent(String name, String description, List<Step> steps, Evaluator evaluator, int maxIterations) {
        super(name, description);
        this.steps = List.copyOf(steps);
        this.evaluator = evaluator;
        this.maxIterations = Math.max(1, maxIterations);
    }

    public static Builder builder() {
        return new Builder();
    }

    public Map<String, Object> topology() {
        List<Map<String, Object>> stepList = new ArrayList<>();
        for (Step s : steps) {
            stepList.add(Map.of("id", s.id(), "label", s.label(), "type", s.type(),
                    "description", s.description() == null ? "" : s.description()));
        }
        return Map.of("name", getName(), "maxIterations", maxIterations, "steps", stepList);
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
            LoopContext ctx = new LoopContext(task, rc, maxIterations);
            return Flux.concat(
                    Flux.just(custom("loop.start", kv("name", getName(), "maxIterations", maxIterations,
                            "task", task, "stepCount", steps.size()))),
                    iterate(ctx, 1));
        });
    }

    private Flux<AgentEvent> iterate(LoopContext ctx, int iteration) {
        if (isInterrupted()) {
            return Flux.just(custom("loop.end", kv("name", getName(), "status", "INTERRUPTED",
                    "iterations", iteration - 1, "done", false)));
        }
        ctx.beginIteration(iteration);
        Flux<AgentEvent> stepsFlux = Flux.empty();
        for (Step step : steps) {
            stepsFlux = stepsFlux.concatWith(runStep(step, ctx, iteration));
        }
        return Flux.concat(
                Flux.just(custom("loop.iteration_start", kv(
                        "iteration", iteration, "maxIterations", maxIterations))),
                stepsFlux,
                Flux.defer(() -> {
                    LoopDecision decision = evaluator.evaluate(ctx);
                    ctx.recordDecision(decision);
                    Map<String, Object> evalData = kv("iteration", iteration,
                            "done", decision.done(), "score", decision.score(),
                            "issues", decision.issues() == null ? List.of() : decision.issues(),
                            "feedback", decision.feedback() == null ? "" : decision.feedback());
                    Flux<AgentEvent> evalEvent = Flux.just(custom("loop.evaluate", evalData));
                    boolean last = iteration >= maxIterations;
                    if (decision.done() || last) {
                        String status = decision.done()
                                ? (iteration == 1 ? "PASSED" : "PASSED_AFTER_REFINE")
                                : "MAX_ITERATIONS";
                        return evalEvent.concatWith(Flux.just(custom("loop.end", kv(
                                "name", getName(), "status", status, "iterations", iteration,
                                "done", decision.done(), "score", decision.score(),
                                "issues", decision.issues() == null ? List.of() : decision.issues()))));
                    }
                    return evalEvent
                            .concatWith(Flux.just(custom("loop.retry", kv(
                                    "nextIteration", iteration + 1, "feedback",
                                    decision.feedback() == null ? "" : decision.feedback()))))
                            .concatWith(iterate(ctx, iteration + 1));
                }));
    }

    private Flux<AgentEvent> runStep(Step step, LoopContext ctx, int iteration) {
        if (!step.when().test(ctx)) return Flux.empty();
        long start = System.currentTimeMillis();
        StringBuilder visible = new StringBuilder();
        Flux<AgentEvent> action = Flux.defer(() -> step.action().execute(ctx))
                .doOnNext(ev -> {
                    if (ev instanceof TextBlockDeltaEvent d && d.getDelta() != null) visible.append(d.getDelta());
                })
                .onErrorResume(ex -> Flux.just(custom("loop.error", kv(
                        "iteration", iteration, "stepId", step.id(),
                        "message", ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage()))));
        return Flux.concat(
                Flux.just(custom("loop.step_start", kv("iteration", iteration, "stepId", step.id(),
                        "label", step.label(), "type", step.type(),
                        "description", step.description() == null ? "" : step.description()))),
                action,
                Flux.defer(() -> {
                    String output = visible.toString();
                    ctx.appendAnswer(output);
                    ctx.put("output:" + step.id(), output);
                    return Flux.just(custom("loop.step_end", kv("iteration", iteration, "stepId", step.id(),
                            "label", step.label(), "type", step.type(), "status", "SUCCESS",
                            "elapsedMs", System.currentTimeMillis() - start, "outputLength", output.length())));
                }));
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
                .textContent("LoopAgent 执行已被中断。").build());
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

    private static CustomEvent custom(String name, Map<String, Object> value) {
        return new CustomEvent(name, value);
    }

    private static Map<String, Object> kv(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            map.put(String.valueOf(pairs[i]), pairs[i + 1] == null ? "" : pairs[i + 1]);
        }
        return map;
    }

    public static final class Builder {
        private String name = "loop-agent";
        private String description = "循环编排智能体";
        private final List<Step> steps = new ArrayList<>();
        private Evaluator evaluator;
        private int maxIterations = 3;

        public Builder name(String name) {
            this.name = name;
            return this;
        }

        public Builder description(String description) {
            this.description = description;
            return this;
        }

        public Builder maxIterations(int maxIterations) {
            this.maxIterations = maxIterations;
            return this;
        }

        public Builder step(String id, String label, String type, String description, StepAction action) {
            this.steps.add(new Step(id, label, type, description, action));
            return this;
        }

        public Builder step(String id, String label, String type, String description,
                            Predicate<LoopContext> when, StepAction action) {
            this.steps.add(new Step(id, label, type, description, when, action));
            return this;
        }

        public Builder evaluator(Evaluator evaluator) {
            this.evaluator = evaluator;
            return this;
        }

        public LoopAgent build() {
            if (steps.isEmpty()) throw new IllegalArgumentException("LoopAgent 至少需要一个步骤");
            if (evaluator == null) throw new IllegalArgumentException("LoopAgent 需要配置评估器（终止条件）");
            return new LoopAgent(name, description, steps, evaluator, maxIterations);
        }
    }
}
