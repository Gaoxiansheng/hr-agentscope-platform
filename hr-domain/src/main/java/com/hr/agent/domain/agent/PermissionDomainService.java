package com.hr.agent.domain.agent;

import com.hr.agent.common.HrRole;
import com.hr.agent.common.HrUserContext;
import com.hr.agent.domain.agent.AgentDomainModels.Decision;
import com.hr.agent.domain.agent.AgentDomainModels.PermissionPolicy;

import java.util.List;
import java.util.Set;

/**
 * 权限决策领域服务：RBAC + 工具粒度策略 + 敏感操作三态（ALLOW/ASK/DENY）。
 * 与 AgentScope PermissionDecision 对齐，并作为 ToolCallInterceptor 的领域内核。
 */
public class PermissionDomainService {

    /** 高风险工具：默认需要 HITL 人工确认。 */
    public static final Set<String> SENSITIVE_TOOLS = Set.of(
            "hr_employee_delete", "hr_offboarding", "hr_salary_summary",
            "hr_employee_update", "hr_policy_delete", "hr_permission_update");

    /** 只读工具。 */
    public static final Set<String> READ_ONLY_TOOLS = Set.of(
            "hr_employee_query", "hr_employee_get", "hr_roster_stats", "hr_policy_retrieve",
            "hr_employment_history", "hr_candidate_list", "hr_leave_list", "hr_performance_list",
            "hr_training_list", "hr_audit_query", "hr_skill_catalog", "hr_department_list");

    private final AgentDomainModels.AgentGovernanceRepository repository;

    public PermissionDomainService(AgentDomainModels.AgentGovernanceRepository repository) {
        this.repository = repository;
    }

    public record Verdict(Decision decision, String reason, String requiredPermission) {}

    public Verdict decide(HrUserContext user, String toolName, java.util.Map<String, Object> input) {
        if (user == null) {
            return new Verdict(Decision.DENY, "缺少认证身份，按最小权限原则拒绝", "hr:read");
        }
        HrRole role = user.role();
        if (role == HrRole.HR_ADMIN && !"BYPASS".equalsIgnoreCase(user.permissionMode())) {
            // 管理员仍需对不可逆删除与离职做二次确认，除非显式切换 BYPASS 模式
            if (toolName.equals("hr_employee_delete") || toolName.equals("hr_offboarding")) {
                return new Verdict(Decision.ASK, "管理员执行不可逆人事操作需人工确认", "hr:lifecycle");
            }
            return new Verdict(Decision.ALLOW, "HR_ADMIN 放行", "*");
        }

        List<PermissionPolicy> policies = repository.findPermissionPolicies(role.code());
        // 精确工具策略优先
        for (PermissionPolicy p : policies) {
            if (p.toolName().equals(toolName) || p.toolName().equals("*")) {
                if (p.decision() == Decision.DENY) {
                    return new Verdict(Decision.DENY, "角色策略显式拒绝: " + p.description(), p.toolName());
                }
                if (p.decision() == Decision.ASK) {
                    return new Verdict(Decision.ASK, "高风险操作需人工审批: " + p.description(), p.toolName());
                }
                if (!toolName.equals("*") && p.decision() == Decision.ALLOW) {
                    break;
                }
            }
        }

        String required = requiredPermission(toolName);
        if (!user.can(required)) {
            return new Verdict(Decision.DENY, "角色 " + role.label() + " 缺少权限 " + required, required);
        }
        if ("hr:salary:read".equals(required) && !user.isSensitiveAllowed()) {
            return new Verdict(Decision.DENY, "薪酬数据仅授权角色可见", required);
        }
        if (SENSITIVE_TOOLS.contains(toolName) && !"DONT_ASK".equalsIgnoreCase(user.permissionMode())) {
            return new Verdict(Decision.ASK, "敏感工具调用需要人工确认", required);
        }
        if ("ACCEPT_EDITS".equalsIgnoreCase(user.permissionMode()) || "BYPASS".equalsIgnoreCase(user.permissionMode())) {
            return new Verdict(Decision.ALLOW, "当前权限模式允许自动放行", required);
        }
        return new Verdict(Decision.ALLOW, "RBAC 校验通过", required);
    }

    public String requiredPermission(String toolName) {
        if (toolName == null) return "hr:read";
        if (toolName.startsWith("mcp__")) return "hr:mcp:call";
        if (READ_ONLY_TOOLS.contains(toolName)) {
            if ("hr_audit_query".equals(toolName)) return "hr:audit:read";
            if ("hr_policy_retrieve".equals(toolName)) return "hr:rag:read";
            return "hr:read";
        }
        if (toolName.equals("hr_salary_summary") || toolName.equals("hr_payroll_export")) return "hr:salary:read";
        if (toolName.equals("hr_policy_create") || toolName.equals("hr_policy_delete")) return "hr:rag:write";
        if (toolName.equals("hr_skill_execute") || toolName.equals("hr_skill_catalog")) return "hr:read";
        return "hr:write";
    }

    public boolean isReadOnly(String toolName) {
        return READ_ONLY_TOOLS.contains(toolName) || (toolName != null && toolName.startsWith("mcp__"));
    }
}
