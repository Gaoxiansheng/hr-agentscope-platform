package com.hr.agent.common;

import java.util.Set;

/**
 * 人事系统角色：用于 RBAC 权限控制与 AgentScope 三态权限决策。
 */
public enum HrRole {
    HR_ADMIN("hr_admin", "人事管理员", Set.of("*")),
    HR_MANAGER("hr_manager", "人事经理", Set.of("hr:read", "hr:write", "hr:lifecycle", "hr:rag:write", "hr:skill:edit", "hr:audit:read", "hr:salary:read")),
    HR_SPECIALIST("hr_specialist", "人事专员", Set.of("hr:read", "hr:write", "hr:lifecycle", "hr:rag:read", "hr:audit:read")),
    DEPT_MANAGER("dept_manager", "部门经理", Set.of("hr:read:dept", "hr:lifecycle:approve", "hr:rag:read")),
    AUDITOR("auditor", "审计员", Set.of("hr:read", "hr:audit:read", "hr:rag:read")),
    EMPLOYEE("employee", "普通员工", Set.of("hr:read:self", "hr:rag:read"));

    private final String code;
    private final String label;
    private final Set<String> permissions;

    HrRole(String code, String label, Set<String> permissions) {
        this.code = code;
        this.label = label;
        this.permissions = permissions;
    }

    public String code() { return code; }

    public String label() { return label; }

    public Set<String> permissions() { return permissions; }

    public boolean has(String permission) {
        return permissions.contains("*") || permissions.contains(permission);
    }

    public static HrRole fromCode(String code) {
        if (code == null || code.isBlank()) {
            return EMPLOYEE;
        }
        for (HrRole role : values()) {
            if (role.code.equalsIgnoreCase(code) || role.name().equalsIgnoreCase(code)) {
                return role;
            }
        }
        return EMPLOYEE;
    }
}
