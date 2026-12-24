package com.hr.agent.infrastructure.agentscope.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 本地规则式演示模型（实现 AgentScope Model 接口）。
 * 未配置 DASHSCOPE_API_KEY / OPENAI_API_KEY 时自动启用，使 ReAct 推理 → 工具调用 → 观察 → 回答
 * 的完整循环可离线运行；配置真实 API Key 后由 ModelRegistry 解析的真实大模型替代。
 *
 * <p>支持一次响应内发起多个 ToolUseBlock（多意图并行工具调用），并把统计结果整理成 Markdown 表格，
 * 把制度检索结果整理为带出处的条款摘要。</p>
 */
public class LocalDemoModel implements Model {

    private static final Pattern EMPLOYEE_ID = Pattern.compile("\\b(E\\d{4}|E10\\d{2})\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern DEPT_ID = Pattern.compile("\\b(D\\d{3})\\b", Pattern.CASE_INSENSITIVE);
    private static final String[] CN_NUM = {"一", "二", "三", "四", "五"};

    private static final Map<String, String> DEPT_NAME_TO_ID = Map.of(
            "集团总部", "D001", "研发中心", "D002", "产品与设计部", "D003", "人力资源部", "D004",
            "市场与销售部", "D005", "财务与法务部", "D006", "客户成功部", "D007");

    private final String name;

    public LocalDemoModel(String name) {
        this.name = name == null ? "local-demo-model" : name;
    }

    @Override
    public String getModelName() {
        return name;
    }

    @Override
    public int getContextWindowSize() {
        return 32768;
    }

    @Override
    public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        return Flux.defer(() -> Flux.just(respond(messages, tools)));
    }

    private ChatResponse respond(List<Msg> messages, List<ToolSchema> tools) {
        if (messages == null || messages.isEmpty()) {
            return text("您好，我是人事智能体。请问需要查询花名册、办理入转调离还是检索制度？");
        }
        Msg last = messages.get(messages.size() - 1);
        List<ToolResultBlock> results = collectToolResults(messages);
        org.slf4j.LoggerFactory.getLogger(LocalDemoModel.class).debug("[LocalDemo] msgs={} toolResults={}",
                messages.size(), results.stream().map(ToolResultBlock::getName).toList());
        if (!results.isEmpty()) {
            return text(summarize(results));
        }

        String query = lastUserText(messages);
        String lower = query.toLowerCase(Locale.ROOT);
        List<ToolSpec> specs = matchTools(lower, query);
        List<ContentBlock> calls = new ArrayList<>();
        if (tools != null) {
            for (ToolSpec spec : specs) {
                boolean available = tools.stream().anyMatch(t -> t.getName().equals(spec.name()));
                if (!available) continue;
                Map<String, Object> input = extractInput(spec.name(), query);
                calls.add(new ToolUseBlock("call_" + UUID.randomUUID().toString().substring(0, 8), spec.name(), input));
            }
        }
        if (!calls.isEmpty()) {
            return new ChatResponse("resp_" + UUID.randomUUID().toString().substring(0, 8),
                    calls, new ChatUsage(120, 45, 0.01),
                    Map.of("mode", "local-demo", "selectedTools", calls.size()), "tool_calls");
        }
        return text(helpMessage(tools));
    }

    /**
     * 收集本轮用户消息之后的所有工具结果。AgentScope 会把同一响应中的多个工具调用结果
     * 分别放入独立的 TOOL 角色消息，因此需要从后向前聚合并保持调用顺序。
     */
    private List<ToolResultBlock> collectToolResults(List<Msg> messages) {
        List<List<ToolResultBlock>> batches = new ArrayList<>();
        for (int i = messages.size() - 1; i >= 0; i--) {
            Msg m = messages.get(i);
            if (m.getRole() == io.agentscope.core.message.MsgRole.USER) break;
            if (m.getRole() == io.agentscope.core.message.MsgRole.TOOL) {
                List<ToolResultBlock> blocks = m.getContentBlocks(ToolResultBlock.class);
                if (!blocks.isEmpty()) batches.add(0, blocks);
            }
        }
        List<ToolResultBlock> all = new ArrayList<>();
        for (List<ToolResultBlock> b : batches) all.addAll(b);
        return all;
    }

    // ======================= 结果整理 =======================

    private String summarize(List<ToolResultBlock> results) {
        List<String> sections = new ArrayList<>();
        int index = 0;
        for (ToolResultBlock r : results) {
            String output = outputText(r);
            String tool = r.getName() == null ? "" : r.getName();
            if ("hr_roster_stats".equals(tool)) {
                sections.add(statsSection("### " + CN_NUM[Math.min(index, 4)] + "、各部门人数统计", output));
                index++;
            } else if ("hr_policy_retrieve".equals(tool)) {
                sections.add(policySection("### " + CN_NUM[Math.min(index, 4)] + "、制度依据与要点", output));
                index++;
            } else if ("hr_employee_query".equals(tool)) {
                sections.add(employeeSection("### " + CN_NUM[Math.min(index, 4)] + "、花名册查询结果", output));
                index++;
            } else if ("hr_employee_get".equals(tool)) {
                sections.add(employeeDetailSection("### " + CN_NUM[Math.min(index, 4)] + "、员工档案", output));
                index++;
            } else {
                String body = output.isBlank() ? "（工具无返回内容）" : truncate(output, 1200);
                sections.add("### " + CN_NUM[Math.min(index, 4)] + "、" + toolLabel(tool) + "\n\n" + body);
                index++;
            }
            if (index >= 4) break;
        }
        String body = String.join("\n\n", sections);
        if (body.isBlank()) {
            return "已执行工具调用，但未获取到有效数据，请补充员工编号或换个说法重试。";
        }
        return body + "\n\n如需继续办理入职、转正、调岗、离职，或查看某位员工档案，请告诉我员工编号或姓名。";
    }


    private String summarizeSectionsWithRenderer(String tool, String heading, String json) {
        return com.hr.agent.infrastructure.agentscope.render.HrResultRenderer.renderToolResult(tool, heading, json);
    }

    private String statsSection(String heading, String json) {
        return summarizeSectionsWithRenderer("hr_roster_stats", heading, json);
    }

    private String policySection(String heading, String json) {
        return summarizeSectionsWithRenderer("hr_policy_retrieve", heading, json);
    }

    private String employeeSection(String heading, String json) {
        return summarizeSectionsWithRenderer("hr_employee_query", heading, json);
    }

    private String employeeDetailSection(String heading, String json) {
        return summarizeSectionsWithRenderer("hr_employee_get", heading, json);
    }

    private static String toolLabel(String tool) {
        return switch (tool) {
            case "hr_employee_query" -> "花名册查询结果";
            case "hr_employee_get" -> "员工档案";
            case "hr_department_list" -> "组织架构";
            case "hr_employment_history" -> "异动流水";
            case "hr_audit_query" -> "审计日志";
            case "hr_candidate_list" -> "候选人名单";
            case "hr_leave_list" -> "请假记录";
            case "hr_performance_list" -> "绩效记录";
            case "hr_training_list" -> "培训计划";
            case "hr_skill_catalog" -> "Skill 目录";
            default -> "工具执行结果（" + tool + "）";
        };
    }

    private static String outputText(ToolResultBlock r) {
        StringBuilder sb = new StringBuilder();
        if (r.getOutput() != null) {
            for (ContentBlock b : r.getOutput()) {
                if (b instanceof TextBlock tb && tb.getText() != null) sb.append(tb.getText());
            }
        }
        return sb.toString().trim();
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) + "\n…（内容较长，已截断）" : s;
    }

    private String helpMessage(List<ToolSchema> tools) {
        int count = tools == null ? 0 : tools.size();
        return """
                您好，我是 HR AgentScope 智能体（当前为离线演示推理模式，配置 DASHSCOPE_API_KEY 后自动切换为通义千问大模型）。
                我可以帮您完成以下人事业务（当前已装配 %d 个工具）：

                • 花名册：查询全部/按部门统计员工（例：查询研发中心花名册、统计各部门人数）
                • 员工详情：查询 E1008 的档案与年假余额
                • 入职：办理新员工入职 张小明 到研发中心 高级Java工程师
                • 转正：办理 E1017 转正
                • 调岗：将 E1011 调岗到产品与设计部 后端架构师
                • 离职：办理 E1019 离职，原因 个人发展
                • 制度问答：试用期多久？实习期手册有哪些注意事项？离职交接清单有哪些？年假怎么算？
                • 复合问题：可以一次问多件事，例如“统计各部门人数 + 实习期手册和注意事项”

                请直接输入您的需求。""".formatted(count);
    }

    private String lastUserText(List<Msg> messages) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            Msg m = messages.get(i);
            if (m.getRole() == io.agentscope.core.message.MsgRole.USER
                    && m.getTextContent() != null && !m.getTextContent().isBlank()) {
                return m.getTextContent();
            }
        }
        return "";
    }

    private record ToolSpec(String name, String reason) {}

    /**
     * 多意图识别：写操作（入转调离/增删改）互斥优先返回单个工具；
     * 查询类问题可同时命中“花名册统计”与“制度检索”，从而在一轮 ReAct 中并行调用多个工具。
     */
    private List<ToolSpec> matchTools(String q, String raw) {
        boolean hasEmpId = EMPLOYEE_ID.matcher(raw).find();
        boolean actionVerb = hasEmpId || q.contains("办理") || q.contains("将") || q.contains("把") || q.contains("执行");

        // ---------- 写操作 / 状态迁移（互斥） ----------
        if (q.contains("删除")) return List.of(new ToolSpec("hr_employee_delete", "删除"));
        if (q.contains("修改") || q.contains("更新档案") || q.contains("调整薪资")) {
            return List.of(new ToolSpec("hr_employee_update", "修改"));
        }
        if (q.contains("新增员工") || (q.contains("办理") && q.contains("入职"))) {
            return List.of(new ToolSpec("hr_onboarding", "入职"));
        }
        if (q.contains("转正") && actionVerb) return List.of(new ToolSpec("hr_regularization", "转正"));
        if ((q.contains("调岗") || q.contains("调动") || q.contains("转岗")) && (actionVerb || q.contains("到"))) {
            return List.of(new ToolSpec("hr_transfer", "调岗"));
        }
        if ((q.contains("离职") || q.contains("退工")) && actionVerb
                && !q.contains("制度") && !q.contains("清单") && !q.contains("规定") && !q.contains("多久")) {
            return List.of(new ToolSpec("hr_offboarding", "离职"));
        }

        // 指定员工编号且询问档案/余额时，优先查员工详情（避免“年假”等词被制度检索抢走）
        if (hasEmpId && (q.contains("档案") || q.contains("详情") || q.contains("余额") || q.contains("个人信息"))) {
            return List.of(new ToolSpec("hr_employee_get", "员工详情"));
        }

        // ---------- 查询类：可多意图并行 ----------
        List<ToolSpec> specs = new ArrayList<>();
        boolean salarySummary = q.contains("薪酬汇总") || q.contains("薪资成本") || q.contains("工资总额") || q.contains("薪酬统计");
        boolean stats = !salarySummary && (q.contains("在职人数") || q.contains("总人数") || q.contains("统计")
                || q.contains("各部门") || q.contains("人数") || q.contains("花名册统计") || q.contains("报表") || q.contains("汇总"));
        boolean policy = q.contains("制度") || q.contains("规定") || q.contains("手册") || q.contains("注意事项")
                || q.contains("须知") || q.contains("规范") || q.contains("年假") || q.contains("试用期")
                || q.contains("实习期") || q.contains("社保") || q.contains("保密") || q.contains("考勤")
                || q.contains("多久") || q.contains("怎么算") || q.contains("政策") || q.contains("流程")
                || q.contains("条件") || q.contains("材料") || q.contains("交接清单")
                || (q.contains("离职") && !actionVerb) || (q.contains("入职") && !actionVerb)
                || (q.contains("转正") && !actionVerb) || (q.contains("调岗") && !actionVerb);

        if (stats) specs.add(new ToolSpec("hr_roster_stats", "统计"));
        if (salarySummary) specs.add(new ToolSpec("hr_salary_summary", "薪酬"));
        if (policy) specs.add(new ToolSpec("hr_policy_retrieve", "制度"));
        if (!specs.isEmpty()) return specs;

        // ---------- 其他只读业务查询 ----------
        if (q.contains("审计") || q.contains("日志")) return List.of(new ToolSpec("hr_audit_query", "审计"));
        if (q.contains("技能") || q.contains("skill")) return List.of(new ToolSpec("hr_skill_catalog", "技能"));
        if (q.contains("候选人") || q.contains("招聘")) return List.of(new ToolSpec("hr_candidate_list", "招聘"));
        if (q.contains("请假记录") || q.contains("休假记录") || q.contains("请假列表")) {
            return List.of(new ToolSpec("hr_leave_list", "请假"));
        }
        if (q.contains("绩效") && !q.contains("制度") && !q.contains("规定")) {
            return List.of(new ToolSpec("hr_performance_list", "绩效"));
        }
        if (q.contains("培训")) return List.of(new ToolSpec("hr_training_list", "培训"));
        if (q.contains("部门") || q.contains("组织架构")) return List.of(new ToolSpec("hr_department_list", "部门"));
        if (q.contains("异动") || q.contains("历史") || q.contains("流水")) {
            return List.of(new ToolSpec("hr_employment_history", "异动"));
        }
        if (hasEmpId || q.contains("员工") || q.contains("花名册") || q.contains("查询")) {
            if (hasEmpId || q.contains("档案") || q.contains("详情")) {
                return List.of(new ToolSpec("hr_employee_get", "员工详情"));
            }
            return List.of(new ToolSpec("hr_employee_query", "花名册"));
        }
        return List.of();
    }

    private Map<String, Object> extractInput(String tool, String query) {
        Map<String, Object> input = new LinkedHashMap<>();
        Matcher emp = EMPLOYEE_ID.matcher(query);
        Matcher dept = DEPT_ID.matcher(query);
        String empId = emp.find() ? emp.group(1).toUpperCase(Locale.ROOT) : null;
        String deptId = dept.find() ? dept.group(1).toUpperCase(Locale.ROOT) : null;
        if (deptId == null) {
            for (var entry : DEPT_NAME_TO_ID.entrySet()) {
                if (query.contains(entry.getKey())) { deptId = entry.getValue(); break; }
            }
        }

        switch (tool) {
            case "hr_employee_get" -> input.put("employeeIdOrNo", empId == null ? "" : empId);
            case "hr_regularization", "hr_transfer", "hr_offboarding",
                 "hr_employee_delete", "hr_employee_update", "hr_employment_history" -> {
                input.put("employeeId", empId == null ? "" : empId);
                if (tool.equals("hr_offboarding")) {
                    input.put("reason", extractReason(query, "个人发展"));
                }
                if (tool.equals("hr_employee_delete")) {
                    input.put("reason", extractReason(query, "档案清理"));
                }
                if (tool.equals("hr_transfer")) {
                    if (deptId != null) input.put("departmentId", deptId);
                    input.put("reason", extractReason(query, "业务发展需要"));
                }
            }
            case "hr_employee_query" -> {
                if (deptId != null) input.put("departmentId", deptId);
                input.put("size", 20);
            }
            case "hr_onboarding" -> {
                input.put("name", extractName(query));
                input.put("departmentId", deptId == null ? "D002" : deptId);
                input.put("position", extractAfter(query, "工程师", "专员", "经理", "设计师", "架构师"));
                input.put("jobLevel", "P6");
            }
            case "hr_policy_retrieve" -> input.put("query", policySubQuery(query));
            case "hr_employee_create" -> {
                input.put("name", extractName(query));
                input.put("departmentId", deptId == null ? "D002" : deptId);
                input.put("position", "人事专员");
            }
            default -> { }
        }
        return input;
    }

    /** 从复合问题中截取与制度检索相关的子句，避免“统计各部门人数”等噪声稀释检索。 */
    private static String policySubQuery(String raw) {
        String q = raw == null ? "" : raw.trim();
        String[] marks = {"实习期", "试用期", "制度", "规定", "手册", "注意事项", "须知", "年假", "考勤",
                "社保", "保密", "离职", "入职", "转正", "调岗", "薪酬", "绩效", "请假", "流程", "规范"};
        int idx = -1;
        for (String m : marks) {
            int i = q.indexOf(m);
            if (i >= 0 && (idx < 0 || i < idx)) idx = i;
        }
        String sub = idx > 0 ? q.substring(idx) : q;
        sub = sub.replaceAll("[，,。；;?？!！\\s]+$", "");
        return sub.length() > 80 ? sub.substring(0, 80) : sub;
    }

    private static String extractName(String query) {
        Matcher m = Pattern.compile("([\\u4e00-\\u9fa5]{2,3})(?:入职|到|加入|调岗)").matcher(query);
        if (m.find()) return m.group(1);
        return "新同事";
    }

    private static String extractAfter(String query, String... candidates) {
        for (String c : candidates) {
            if (query.contains(c)) return c;
        }
        return "专员";
    }

    private static String extractReason(String query, String fallback) {
        Matcher m = Pattern.compile("原因[：:为是]?\\s*([\\u4e00-\\u9fa5A-Za-z0-9]{2,20})").matcher(query);
        return m.find() ? m.group(1) : fallback;
    }

    private static ChatResponse text(String content) {
        return new ChatResponse("resp_" + UUID.randomUUID().toString().substring(0, 12),
                List.of(TextBlock.builder().text(content).build()),
                new ChatUsage(80, content.length() / 2, 0.01),
                Map.of("mode", "local-demo"), "stop");
    }
}
