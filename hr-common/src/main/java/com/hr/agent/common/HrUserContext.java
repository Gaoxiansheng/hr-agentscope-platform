package com.hr.agent.common;

import java.util.Set;

/**
 * 通过 AgentScope RuntimeContext 类型化属性注入到 @Tool 方法的调用方身份。
 * 注意：不放进 MsgContext.extra，避免污染 Gateway session key。
 *
 * @param userId        登录用户 ID
 * @param username      登录名
 * @param displayName   显示名
 * @param role          主角色
 * @param departmentId  所属部门（用于行级数据权限）
 * @param permissionMode AgentScope 权限模式：DEFAULT / ACCEPT_EDITS / EXPLORE / BYPASS / DONT_ASK
 */
public record HrUserContext(
        String userId,
        String username,
        String displayName,
        HrRole role,
        String departmentId,
        String permissionMode,
        Set<String> extraPermissions) {

    public static HrUserContext of(String userId, String username, String displayName,
                                   HrRole role, String departmentId, String permissionMode) {
        return new HrUserContext(userId, username, displayName, role, departmentId,
                permissionMode == null ? "DEFAULT" : permissionMode, Set.of());
    }

    public static HrUserContext adminDemo() {
        return of("u_hr_admin", "admin", "系统管理员", HrRole.HR_ADMIN, "D001", "ACCEPT_EDITS");
    }

    public boolean can(String permission) {
        return role.has(permission) || extraPermissions.contains(permission);
    }

    public boolean isSensitiveAllowed() {
        return can("hr:salary:read") || role == HrRole.HR_ADMIN;
    }
}
