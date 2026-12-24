package com.hr.agent.infrastructure.agentscope.render;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 人事工具结果 Markdown 渲染器：把 hr_* 工具返回的 JSON 统一渲染为
 * 表格 / 字段清单 / 制度条款摘要，供离线演示模型与 Graph/Loop 编排节点复用。
 */
public final class HrResultRenderer {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final Map<String, String> STATUS_LABELS = Map.of(
            "ACTIVE", "在职", "PROBATION", "试用期", "ON_LEAVE", "休假中",
            "TRANSFERRING", "调岗中", "OFFBOARDING", "待离职", "LEFT", "已离职");

    private static final Map<String, String> EMPLOYEE_FIELD_LABELS = new LinkedHashMap<>();

    static {
        EMPLOYEE_FIELD_LABELS.put("employeeNo", "工号");
        EMPLOYEE_FIELD_LABELS.put("name", "姓名");
        EMPLOYEE_FIELD_LABELS.put("gender", "性别");
        EMPLOYEE_FIELD_LABELS.put("departmentName", "部门");
        EMPLOYEE_FIELD_LABELS.put("departmentId", "部门编号");
        EMPLOYEE_FIELD_LABELS.put("position", "岗位");
        EMPLOYEE_FIELD_LABELS.put("jobLevel", "职级");
        EMPLOYEE_FIELD_LABELS.put("employmentType", "用工类型");
        EMPLOYEE_FIELD_LABELS.put("status", "状态");
        EMPLOYEE_FIELD_LABELS.put("hireDate", "入职日期");
        EMPLOYEE_FIELD_LABELS.put("regularDate", "转正日期");
        EMPLOYEE_FIELD_LABELS.put("contractEndDate", "合同到期");
        EMPLOYEE_FIELD_LABELS.put("managerId", "汇报对象");
        EMPLOYEE_FIELD_LABELS.put("location", "办公地");
        EMPLOYEE_FIELD_LABELS.put("salaryMonthly", "月薪");
        EMPLOYEE_FIELD_LABELS.put("annualLeaveRemaining", "年假余额（天）");
        EMPLOYEE_FIELD_LABELS.put("email", "邮箱");
        EMPLOYEE_FIELD_LABELS.put("phone", "电话");
        EMPLOYEE_FIELD_LABELS.put("remark", "备注");
    }

    private HrResultRenderer() {}

    /** 按工具名选择渲染方式；未识别工具回退为截断后的原始文本。 */
    public static String renderToolResult(String tool, String heading, String json) {
        return switch (tool == null ? "" : tool) {
            case "hr_roster_stats" -> statsSection(heading, json);
            case "hr_policy_retrieve" -> policySection(heading, json);
            case "hr_employee_query" -> employeeSection(heading, json);
            case "hr_employee_get" -> employeeDetailSection(heading, json);
            default -> heading + "\n\n" + truncate(json == null || json.isBlank() ? "（工具无返回内容）" : json, 1200);
        };
    }

    /** 工具返回的 String 可能被框架再包一层 JSON 字符串（形如 "{"a":1}"），这里统一解包。 */
    public static JsonNode parseJson(String raw) throws Exception {
        String s = raw == null ? "" : raw.trim();
        JsonNode node = MAPPER.readTree(s);
        if (node != null && node.isTextual()) {
            node = MAPPER.readTree(node.asText());
        }
        return node;
    }

    /** 把 hr_employee_get 的单人档案 JSON 渲染为键值表格。 */
    public static String employeeDetailSection(String heading, String json) {
        try {
            JsonNode root = parseJson(json);
            if (!root.isObject()) return heading + "\n\n" + truncate(json, 1200);
            StringBuilder sb = new StringBuilder(heading).append("\n\n| 字段 | 内容 |\n| --- | --- |\n");
            for (var e : EMPLOYEE_FIELD_LABELS.entrySet()) {
                JsonNode v = root.path(e.getKey());
                if (v.isMissingNode() || v.isNull()) continue;
                String text = v.asText("");
                if (text.isBlank()) continue;
                if ("status".equals(e.getKey())) text = STATUS_LABELS.getOrDefault(text, text);
                sb.append("| ").append(e.getValue()).append(" | ").append(text).append(" |\n");
            }
            return sb.toString().trim();
        } catch (Exception ex) {
            return heading + "\n\n" + truncate(json, 1200);
        }
    }

    /** 把 hr_employee_query 的 JSON 结果渲染为员工表格。 */
    public static String employeeSection(String heading, String json) {
        try {
            JsonNode root = parseJson(json);
            JsonNode items = root.path("items");
            long total = root.path("total").asLong(items.size());
            StringBuilder sb = new StringBuilder(heading).append("（共 ").append(total).append(" 人");
            if (items.size() < total) sb.append("，当前展示 ").append(items.size()).append(" 人");
            sb.append("）\n\n");
            if (!items.isArray() || items.isEmpty()) {
                return heading + "\n\n未查询到符合条件的员工。";
            }
            sb.append("| 工号 | 姓名 | 部门 | 岗位 | 职级 | 状态 | 入职日期 |\n");
            sb.append("| --- | --- | --- | --- | --- | --- | --- |\n");
            for (JsonNode e : items) {
                String status = e.path("status").asText("");
                sb.append("| ").append(e.path("employeeNo").asText(""))
                        .append(" | ").append(e.path("name").asText(""))
                        .append(" | ").append(e.path("departmentName").asText(e.path("departmentId").asText("")))
                        .append(" | ").append(e.path("position").asText(""))
                        .append(" | ").append(e.path("jobLevel").asText(""))
                        .append(" | ").append(STATUS_LABELS.getOrDefault(status, status))
                        .append(" | ").append(e.path("hireDate").asText(""))
                        .append(" |\n");
            }
            return sb.toString().trim();
        } catch (Exception ex) {
            return heading + "\n\n" + truncate(json, 1200);
        }
    }

    /** 把 hr_roster_stats 的 JSON 结果渲染为 Markdown 表格。 */
    public static String statsSection(String heading, String json) {
        try {
            JsonNode root = parseJson(json);
            long total = root.path("total").asLong(0);
            Map<String, JsonNode> deptById = new LinkedHashMap<>();
            for (JsonNode d : root.path("departments")) {
                deptById.put(d.path("name").asText(d.path("id").asText("")), d);
            }
            StringBuilder sb = new StringBuilder(heading).append("（总计 ").append(total).append(" 人）\n\n");
            sb.append("| 部门 | 部门编号 | 负责人 | 在册人数 | 占比 |\n");
            sb.append("| --- | --- | --- | ---: | ---: |\n");
            var fields = root.path("byDepartment").fields();
            while (fields.hasNext()) {
                var e = fields.next();
                JsonNode dept = deptById.get(e.getKey());
                String id = dept == null ? "—" : dept.path("id").asText("—");
                String leader = dept == null ? "" : dept.path("leaderName").asText("");
                if (leader == null || leader.isBlank()) {
                    leader = dept == null ? "" : dept.path("leaderId").asText("");
                }
                if (leader == null || leader.isBlank()) leader = "—";
                long cnt = e.getValue().asLong(0);
                double pct = total == 0 ? 0.0 : cnt * 100.0 / total;
                sb.append("| ").append(e.getKey()).append(" | ").append(id).append(" | ").append(leader)
                        .append(" | ").append(cnt).append(" | ").append(String.format(Locale.ROOT, "%.1f%%", pct)).append(" |\n");
            }
            sb.append("| **合计** | — | — | **").append(total).append("** | 100% |\n");

            JsonNode byStatus = root.path("byStatus");
            if (byStatus.size() > 0) {
                List<String> parts = new ArrayList<>();
                var it = byStatus.fields();
                while (it.hasNext()) {
                    var e = it.next();
                    String label = STATUS_LABELS.getOrDefault(e.getKey(), e.getKey());
                    parts.add(label + "（" + e.getKey() + "）" + e.getValue().asLong() + " 人");
                }
                sb.append("\n**在职状态分布**：").append(String.join(" · ", parts)).append("\n");
            }
            return sb.toString().trim();
        } catch (Exception ex) {
            return heading + "\n\n" + truncate(json, 1200);
        }
    }

    /** 把 hr_policy_retrieve 的 JSON 结果渲染为带出处的制度条款摘要。 */
    public static String policySection(String heading, String json) {
        try {
            JsonNode root = parseJson(json);
            JsonNode results = root.path("results");
            if (!results.isArray() || results.isEmpty()) {
                return heading + "\n\n未在制度知识库中检索到相关条款，请尝试补充关键词（如：实习期、试用期、年假、离职交接）。";
            }
            // 同一制度可能被切分为多个分块命中，按标题聚合后拼接，避免只看到前半部分条款
            LinkedHashMap<String, List<JsonNode>> byTitle = new LinkedHashMap<>();
            for (JsonNode n : results) {
                byTitle.computeIfAbsent(n.path("title").asText("未命名制度"), k -> new ArrayList<>()).add(n);
            }
            String topTitle = byTitle.keySet().iterator().next();
            List<JsonNode> chunks = byTitle.get(topTitle);
            JsonNode top = chunks.get(0);
            String category = top.path("category").asText("");
            String version = top.path("version").asText("");
            double score = top.path("score").asDouble(0);

            StringBuilder content = new StringBuilder();
            for (JsonNode c : chunks) {
                String part = cleanPolicyContent(c.path("content").asText(""));
                if (part.isBlank()) continue;
                if (content.length() > 0) {
                    // 分块之间有重叠字符，去掉前缀重叠部分
                    int overlap = overlapLength(content, part);
                    content.append("\n\n").append(part.substring(overlap));
                } else {
                    content.append(part);
                }
            }

            StringBuilder sb = new StringBuilder(heading).append("\n\n");
            sb.append("**《").append(topTitle).append("》**");
            if (!category.isBlank() || !version.isBlank()) {
                sb.append("（").append(category).append(" · v").append(version).append(" · 相关度 ")
                        .append(String.format(Locale.ROOT, "%.2f", score)).append("）");
            }
            sb.append("\n\n").append(truncate(content.toString(), 2400));
            List<String> others = new ArrayList<>();
            for (var e : byTitle.entrySet()) {
                if (e.getKey().equals(topTitle)) continue;
                others.add("《" + e.getKey() + "》（相关度 "
                        + String.format(Locale.ROOT, "%.2f", e.getValue().get(0).path("score").asDouble(0)) + "）");
                if (others.size() >= 2) break;
            }
            if (!others.isEmpty()) {
                sb.append("\n\n其他相关制度：").append(String.join("、", others));
            }
            return sb.toString();
        } catch (Exception ex) {
            org.slf4j.LoggerFactory.getLogger(HrResultRenderer.class)
                    .warn("[HrResultRenderer] 制度结果解析失败: {} len={}", ex.getMessage(), json == null ? -1 : json.length());
            return heading + "\n\n" + truncate(json, 1200);
        }
    }

    /** 去掉制度正文的一级标题，并把二级标题降级，便于嵌入回复的章节层级。 */
    private static String cleanPolicyContent(String content) {
        String[] lines = content.replace("\r\n", "\n").split("\n", -1);
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            String t = line.trim();
            if (t.startsWith("# ")) {
                continue;
            }
            if (t.startsWith("## ")) {
                sb.append("#### ").append(t.substring(3)).append("\n");
            } else {
                sb.append(line).append("\n");
            }
        }
        return sb.toString().trim();
    }

    /** 计算两段文本首尾的最大重叠长度（用于合并 RAG 相邻分块的重叠字符）。 */
    private static int overlapLength(CharSequence a, CharSequence b) {
        String sa = a.toString().trim();
        String sb = b.toString().trim();
        int max = Math.min(sa.length(), sb.length());
        for (int len = Math.min(max, 120); len > 0; len--) {
            if (sa.regionMatches(sa.length() - len, sb, 0, len)) return len;
        }
        return 0;
    }

    public static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) + "\n…（内容较长，已截断）" : s;
    }
}
