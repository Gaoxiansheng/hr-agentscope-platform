package com.hr.agent.infrastructure.agentscope.orchestration;

import com.hr.agent.infrastructure.agentscope.config.AgentFactory;
import com.hr.agent.infrastructure.agentscope.render.HrResultRenderer;
import com.hr.agent.infrastructure.agentscope.tool.HrToolkitFactory;
import com.hr.agent.infrastructure.persistence.Ids;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.ToolCallParam;
import io.agentscope.core.tool.Toolkit;
import org.springframework.context.annotation.DependsOn;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 图编排与循环编排智能体工厂：
 * <ul>
 *   <li>{@code hr-graph-agent}：人事请求条件路由图 —— 意图路由节点 → 工具节点 / HarnessAgent 执行节点 → 汇聚渲染节点，
 *       支持条件边、分支汇聚、共享状态与环路上限；</li>
 *   <li>{@code hr-loop-agent}：答复质量门禁与自修订循环 —— HarnessAgent 草稿 → 质量门禁评估 → 定向修订 → 复评，
 *       直到通过或达到最大轮次。</li>
 * </ul>
 * 两个智能体均继承 AgentScope AgentBase，输出的事件为 AgentScope AgentEvent（graph.* / loop.* 自定义事件 +
 * 子智能体的原生事件），由 AgentEventMapper 统一映射为 SSE 协议。
 */
@Component
@DependsOn("workspaceInitializer")
public class OrchestrationFactory {

    public static final String GRAPH_AGENT = "hr-graph-agent";
    public static final String LOOP_AGENT = "hr-loop-agent";

    private static final Pattern EMPLOYEE_NO = Pattern.compile("\\b(E\\d{4})\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern DEPT_NO = Pattern.compile("\\b(D\\d{3})\\b", Pattern.CASE_INSENSITIVE);
    private static final String[] CN_NUM = {"一", "二", "三", "四", "五"};
    private static final Map<String, String> DEPT_NAME_TO_ID = Map.of(
            "集团总部", "D001", "研发中心", "D002", "产品与设计部", "D003", "人力资源部", "D004",
            "市场与销售部", "D005", "财务与法务部", "D006", "客户成功部", "D007");

    private static final List<String> POLICY_WORDS = List.of(
            "制度", "规定", "手册", "注意事项", "须知", "规范", "流程", "条件", "政策", "试用期", "实习期",
            "年假", "考勤", "社保", "保密", "离职交接", "多久", "怎么算", "有哪些");
    private static final List<String> DATA_WORDS = List.of(
            "统计", "人数", "部门", "花名册", "查询", "档案", "余额", "工资", "薪酬", "报表", "名单");

    private final AgentFactory agentFactory;
    private final Toolkit toolkit;
    private GraphAgent graphAgent;
    private LoopAgent loopAgent;

    public OrchestrationFactory(AgentFactory agentFactory, HrToolkitFactory toolkitFactory) {
        this.agentFactory = agentFactory;
        this.toolkit = toolkitFactory.create();
    }

    /** 人事请求条件路由图（懒加载单例）。 */
    public synchronized GraphAgent graphAgent() {
        if (graphAgent == null) {
            graphAgent = buildHrGraphAgent();
        }
        return graphAgent;
    }

    /** 答复质量门禁与自修订循环（懒加载单例）。 */
    public synchronized LoopAgent loopAgent() {
        if (loopAgent == null) {
            loopAgent = buildHrLoopAgent();
        }
        return loopAgent;
    }

    public Map<String, Object> topology() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("graph", graphAgent().topology());
        out.put("loop", loopAgent().topology());
        return out;
    }

    // ==================================================================================
    // GraphAgent：人事请求条件路由图
    // ==================================================================================

    private GraphAgent buildHrGraphAgent() {
        String intake = "intake";
        String rosterStats = "roster_stats";
        String rosterQuery = "roster_query";
        String employeeProfile = "employee_profile";
        String policyRetrieve = "policy_retrieve";
        String actionExecute = "action_execute";
        String render = "render";

        return GraphAgent.builder()
                .name(GRAPH_AGENT)
                .description("人事请求条件路由图：意图路由 → 花名册/档案/制度工具节点 或 HarnessAgent 执行节点 → 汇聚渲染")
                .entry(intake)
                .maxSteps(12)
                .node(intake, "意图识别与路由", "router", "解析任务中的员工编号、部门与意图（action / employee / stats / roster / policy）",
                        ctx -> {
                            String task = ctx.task();
                            String q = task.toLowerCase(Locale.ROOT);
                            String empNo = firstMatch(EMPLOYEE_NO, task);
                            String deptId = extractDeptId(task);
                            boolean hasEmp = !empNo.isBlank();
                            boolean actionWord = containsAny(q, "办理", "转正", "调岗", "调动", "转岗", "离职", "入职", "删除", "修改");
                            boolean infoQuery = containsAny(q, "档案", "详情", "余额", "个人信息", "工资", "年假");
                            boolean stats = containsAny(q, "统计", "人数", "分布", "报表", "汇总") || q.contains("在职");
                            boolean policyNeeded = containsAny(q, POLICY_WORDS);
                            boolean rosterWord = containsAny(q, "花名册", "名单", "员工列表", "人员列表") || !deptId.isBlank();

                            String intent;
                            if (hasEmp && actionWord && !infoQuery) intent = "action";
                            else if (hasEmp) intent = "employee";
                            else if (stats) intent = "stats";
                            else if (policyNeeded) intent = "policy";
                            else if (rosterWord) intent = "roster";
                            else intent = "roster";

                            ctx.put("intent", intent).put("employeeNo", empNo).put("deptId", deptId)
                                    .put("policyNeeded", policyNeeded).put("statsNeeded", stats);
                            return Flux.empty();
                        })
                .node(rosterStats, "花名册统计", "tool", "调用 hr_roster_stats 统计总人数、部门分布与状态分布",
                        toolNode("hr_roster_stats", ctx -> Map.of(), "statsJson"))
                .node(rosterQuery, "花名册查询", "tool", "调用 hr_employee_query 按部门查询员工列表",
                        toolNode("hr_employee_query", ctx -> {
                            Map<String, Object> input = new LinkedHashMap<>();
                            if (!ctx.text("deptId").isBlank()) input.put("departmentId", ctx.text("deptId"));
                            input.put("size", 20);
                            return input;
                        }, "employeeListJson"))
                .node(employeeProfile, "读取员工档案", "tool", "调用 hr_employee_get 读取员工档案与年假余额",
                        toolNode("hr_employee_get", ctx -> Map.of("employeeIdOrNo", ctx.text("employeeNo")), "employeeJson"))
                .node(policyRetrieve, "制度检索", "tool", "调用 hr_policy_retrieve 从 RAG 制度库检索适用条款",
                        toolNode("hr_policy_retrieve", ctx -> Map.of("query", trimQuery(ctx.task())), "policyJson"))
                .node(actionExecute, "异动执行（HarnessAgent 节点）", "agent",
                        "将原始任务交给 HarnessAgent 执行入转调离（含工具调用、权限校验与 HITL 人工确认）",
                        ctx -> agentFactory.buildOrchestrator()
                                .streamEvents(new UserMessage(ctx.task()), ctx.runtimeContext()))
                .node(render, "汇聚渲染", "render", "把图状态中的统计 / 花名册 / 档案 / 制度结果渲染为 Markdown 答复",
                        this::renderGraphAnswer)
                // 入口路由：按 intent 走不同分支（action 与 employee 共用档案节点，再按条件分流）
                .edge(GraphAgent.Edge.when(intake, employeeProfile, "intent=action|employee",
                        s -> "action".equals(s.get("intent")) || "employee".equals(s.get("intent"))))
                .edge(GraphAgent.Edge.when(intake, rosterStats, "intent=stats", s -> "stats".equals(s.get("intent"))))
                .edge(GraphAgent.Edge.when(intake, rosterQuery, "intent=roster", s -> "roster".equals(s.get("intent"))))
                .edge(GraphAgent.Edge.when(intake, policyRetrieve, "intent=policy", s -> "policy".equals(s.get("intent"))))
                // 档案节点后：异动或需要制度时进入制度检索，否则直接渲染
                .edge(GraphAgent.Edge.when(employeeProfile, policyRetrieve, "异动前置制度检索",
                        s -> "action".equals(s.get("intent")) || Boolean.TRUE.equals(s.get("policyNeeded"))))
                .edge(employeeProfile, render)
                // 花名册统计后：若任务同时涉及制度（如"统计人数 + 实习手册"）则并联制度检索
                .edge(GraphAgent.Edge.when(rosterStats, policyRetrieve, "复合意图：追加制度检索",
                        s -> Boolean.TRUE.equals(s.get("policyNeeded"))))
                .edge(rosterStats, render)
                .edge(GraphAgent.Edge.when(rosterQuery, policyRetrieve, "复合意图：追加制度检索",
                        s -> Boolean.TRUE.equals(s.get("policyNeeded"))))
                .edge(rosterQuery, render)
                // 制度检索后：异动意图进入 HarnessAgent 执行，其余进入汇聚渲染
                .edge(GraphAgent.Edge.when(policyRetrieve, actionExecute, "intent=action",
                        s -> "action".equals(s.get("intent"))))
                .edge(policyRetrieve, render)
                .edge(render, GraphAgent.END)
                .build();
    }

    private Flux<AgentEvent> renderGraphAnswer(GraphAgent.GraphContext ctx) {
        StringBuilder sb = new StringBuilder();
        int index = 0;
        if (ctx.has("statsJson")) {
            sb.append(HrResultRenderer.statsSection("### " + CN_NUM[Math.min(index++, CN_NUM.length - 1)] + "、各部门人数统计",
                    ctx.text("statsJson"))).append("\n\n");
        }
        if (ctx.has("employeeListJson")) {
            sb.append(HrResultRenderer.employeeSection("### " + CN_NUM[Math.min(index++, CN_NUM.length - 1)] + "、花名册查询结果",
                    ctx.text("employeeListJson"))).append("\n\n");
        }
        if (ctx.has("employeeJson")) {
            sb.append(HrResultRenderer.employeeDetailSection("### " + CN_NUM[Math.min(index++, CN_NUM.length - 1)] + "、员工档案",
                    ctx.text("employeeJson"))).append("\n\n");
        }
        if (ctx.has("policyJson")) {
            sb.append(HrResultRenderer.policySection("### " + CN_NUM[Math.min(index++, CN_NUM.length - 1)] + "、制度依据与要点",
                    ctx.text("policyJson"))).append("\n\n");
        }
        if (sb.length() == 0) {
            sb.append("未能在图中获取到可用数据，请补充员工编号（如 E1008）或明确的查询范围后重试。\n\n");
        }
        sb.append("> 如需继续办理入职、转正、调岗、离职或发起审批，请直接告诉我员工编号与具体事项。");
        String replyId = "graph-" + ctx.runtimeContext().getSessionId();
        return Flux.just(GraphAgent.textDelta(replyId, sb.toString()));
    }

    // ==================================================================================
    // LoopAgent：答复质量门禁与自修订循环
    // ==================================================================================

    private LoopAgent buildHrLoopAgent() {
        String draft = "draft";
        String revise = "revise";

        return LoopAgent.builder()
                .name(LOOP_AGENT)
                .description("答复质量门禁与自修订循环：HarnessAgent 生成答复 → 规则评估器打分 → 未通过项定向修订 → 复评直至通过")
                .maxIterations(3)
                .step(draft, "生成答复草稿", "agent", "调用 HarnessAgent 生成首轮答复（工具调用与 RAG 检索均在节点内完成）",
                        ctx -> ctx.iteration() == 1,
                        ctx -> agentFactory.buildOrchestrator()
                                .streamEvents(new UserMessage(ctx.task()), ctx.runtimeContext()))
                .step(revise, "定向修订", "rule", "根据上一轮质量门禁的未通过项补充数据表、制度依据或下一步建议",
                        ctx -> ctx.iteration() > 1 && !ctx.previousIssues().isEmpty(),
                        this::reviseAnswer)
                .evaluator(this::evaluateAnswerQuality)
                .build();
    }

    /** 质量门禁：内容完整性 / 数据表格 / 制度出处 / 下一步建议四个维度；全部通过才结束循环。 */
    private LoopAgent.LoopDecision evaluateAnswerQuality(LoopAgent.LoopContext ctx) {
        String q = ctx.task().toLowerCase(Locale.ROOT);
        String answer = ctx.answer();
        List<String> issues = new ArrayList<>();
        int total = 0;
        int passed = 0;

        total++;
        if (answer.trim().length() >= 80) passed++;
        else issues.add("答复内容过短或为空（需不少于 80 字）");

        if (containsAny(q, DATA_WORDS)) {
            total++;
            long tableRows = answer.lines().filter(l -> l.trim().startsWith("|")).count();
            if (tableRows >= 3) passed++;
            else issues.add("数据类问题缺少 Markdown 表格支撑（需至少 3 行表格数据）");
        }

        if (containsAny(q, POLICY_WORDS)) {
            total++;
            if (answer.contains("《")) passed++;
            else issues.add("制度类问题缺少制度出处（需包含《制度名称》）");
        }

        total++;
        if (answer.contains("建议") || answer.contains("下一步")) passed++;
        else issues.add("缺少明确的下一步行动建议");

        int score = total == 0 ? 0 : (int) Math.round(passed * 100.0 / total);
        if (issues.isEmpty()) return LoopAgent.LoopDecision.pass(100);
        return LoopAgent.LoopDecision.retry(score, issues,
                "请针对以下未通过项定向修订答复：" + String.join("；", issues));
    }

    /** 修订步骤：只输出补充内容（追加到草稿之后），不同未通过项对应不同的补充动作。 */
    private Flux<AgentEvent> reviseAnswer(LoopAgent.LoopContext ctx) {
        List<String> issues = ctx.previousIssues();
        if (issues.isEmpty()) return Flux.empty();
        String replyId = "loop-" + ctx.iteration();
        List<Flux<AgentEvent>> parts = new ArrayList<>();
        parts.add(Flux.just(GraphAgent.textDelta(replyId,
                "\n\n---\n**补充完善（第 " + ctx.iteration() + " 轮迭代 · 针对上轮质量门禁意见）**\n\n")));
        for (String issue : issues) {
            if (issue.startsWith("答复内容过短")) {
                parts.add(Flux.just(GraphAgent.textDelta(replyId,
                        "**补充说明**\n- 您可继续提供员工编号（如 E1008）、部门名称或具体制度关键词，"
                                + "我会基于真实花名册与制度库给出可核验的完整结论。\n\n")));
            } else if (issue.startsWith("数据类问题缺少")) {
                parts.add(Flux.defer(() -> invokeTool("hr_roster_stats", Map.of(), ctx.runtimeContext())
                        .flatMapMany(json -> Flux.<AgentEvent>just(GraphAgent.textDelta(replyId,
                                HrResultRenderer.statsSection("**补充数据支撑（花名册实时统计）**", json) + "\n\n")))
                        .onErrorResume(ex -> Flux.just(GraphAgent.textDelta(replyId,
                                "**补充数据支撑**：统计工具调用失败（" + message(ex) + "）。\n\n")))));
            } else if (issue.startsWith("制度类问题缺少")) {
                parts.add(Flux.defer(() -> invokeTool("hr_policy_retrieve",
                                Map.of("query", trimQuery(ctx.task())), ctx.runtimeContext())
                        .flatMapMany(json -> Flux.<AgentEvent>just(GraphAgent.textDelta(replyId,
                                HrResultRenderer.policySection("**补充制度依据**", json) + "\n\n")))
                        .onErrorResume(ex -> Flux.just(GraphAgent.textDelta(replyId,
                                "**补充制度依据**：制度检索失败（" + message(ex) + "）。\n\n")))));
            } else if (issue.startsWith("缺少明确")) {
                parts.add(Flux.just(GraphAgent.textDelta(replyId,
                        "**下一步建议**\n"
                                + "- 若需正式办理入职 / 转正 / 调岗 / 离职，请提供员工编号与生效日期，系统将在 HITL 人工确认后执行并保留前后快照。\n"
                                + "- 如需导出统计报表或查看完整制度原文，请继续说明部门范围或制度名称。\n\n")));
            }
        }
        return Flux.concat(parts);
    }

    // ==================================================================================
    // 公共支撑：工具节点、参数抽取
    // ==================================================================================

    private GraphAgent.NodeAction toolNode(String toolName, Function<GraphAgent.GraphContext, Map<String, Object>> inputFn,
                                           String stateKey) {
        return ctx -> invokeTool(toolName, inputFn.apply(ctx), ctx.runtimeContext())
                .flatMapMany(json -> {
                    ctx.put(stateKey, json);
                    return Flux.just(GraphAgent.custom("graph.tool", Map.of(
                            "tool", toolName, "status", "OK", "outputLength", json.length())));
                });
    }

    private Mono<String> invokeTool(String toolName, Map<String, Object> input, RuntimeContext runtimeContext) {
        return Mono.defer(() -> {
            AgentTool tool = toolkit.getTool(toolName);
            if (tool == null) return Mono.error(new IllegalStateException("工具未注册: " + toolName));
            ToolCallParam param = ToolCallParam.builder()
                    .toolUseBlock(new ToolUseBlock("orc_" + Ids.next("CALL"), toolName, input))
                    .input(input)
                    .runtimeContext(runtimeContext == null ? RuntimeContext.empty() : runtimeContext)
                    .build();
            return tool.callAsync(param).map(OrchestrationFactory::extractText);
        }).subscribeOn(reactor.core.scheduler.Schedulers.boundedElastic());
    }

    private static String extractText(ToolResultBlock block) {
        if (block == null || block.getOutput() == null) return "";
        StringBuilder sb = new StringBuilder();
        for (var c : block.getOutput()) {
            if (c instanceof TextBlock tb && tb.getText() != null) sb.append(tb.getText());
        }
        return sb.toString();
    }

    private static String firstMatch(Pattern pattern, String text) {
        if (text == null) return "";
        Matcher m = pattern.matcher(text);
        return m.find() ? m.group(1).toUpperCase(Locale.ROOT) : "";
    }

    private static String extractDeptId(String task) {
        String deptNo = firstMatch(DEPT_NO, task);
        if (!deptNo.isBlank()) return deptNo;
        for (var e : DEPT_NAME_TO_ID.entrySet()) {
            if (task.contains(e.getKey())) return e.getValue();
        }
        return "";
    }

    private static boolean containsAny(String text, String... words) {
        for (String w : words) {
            if (text.contains(w)) return true;
        }
        return false;
    }

    private static boolean containsAny(String text, List<String> words) {
        for (String w : words) {
            if (text.contains(w)) return true;
        }
        return false;
    }

    private static String trimQuery(String task) {
        String q = task == null ? "" : task.trim().replaceAll("[，,。；;?？!！\\s]+$", "");
        return q.length() > 100 ? q.substring(0, 100) : q;
    }

    private static String message(Throwable ex) {
        return ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
    }
}
