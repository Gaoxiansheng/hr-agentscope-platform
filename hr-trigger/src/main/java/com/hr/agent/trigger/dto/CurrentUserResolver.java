package com.hr.agent.trigger.dto;

import com.hr.agent.common.HrRole;
import com.hr.agent.common.HrUserContext;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.Map;

/** 从请求头解析调用方身份（演示环境；生产应对接 SSO/JWT 网关）。 */
@Component
public class CurrentUserResolver {

    public Mono<HrUserContext> resolve(ServerWebExchange exchange) {
        return Mono.fromSupplier(() -> {
            var headers = exchange.getRequest().getHeaders();
            String userId = first(headers.getFirst("X-HR-User-Id"), "u_hr_admin");
            String username = first(headers.getFirst("X-HR-Username"), "admin");
            String displayName = first(headers.getFirst("X-HR-Display-Name"), "系统管理员");
            HrRole role = HrRole.fromCode(first(headers.getFirst("X-HR-Role"), "hr_admin"));
            String dept = first(headers.getFirst("X-HR-Department"), "D001");
            String mode = first(headers.getFirst("X-HR-Permission-Mode"), "ACCEPT_EDITS");
            return HrUserContext.of(userId, username, displayName, role, dept, mode);
        });
    }

    public HrUserContext fromBody(Map<String, Object> body) {
        if (body == null) return HrUserContext.adminDemo();
        String userId = str(body.get("userId"), "u_hr_admin");
        String username = str(body.get("username"), "admin");
        String displayName = str(body.get("displayName"), "系统管理员");
        HrRole role = HrRole.fromCode(str(body.get("role"), "hr_admin"));
        String dept = str(body.get("departmentId"), "D001");
        String mode = str(body.get("permissionMode"), "ACCEPT_EDITS");
        return HrUserContext.of(userId, username, displayName, role, dept, mode);
    }

    private static String first(String v, String fallback) {
        return v == null || v.isBlank() ? fallback : v;
    }

    private static String str(Object v, String fallback) {
        return v == null || String.valueOf(v).isBlank() ? fallback : String.valueOf(v);
    }
}
