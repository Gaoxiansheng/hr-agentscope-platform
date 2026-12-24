package com.hr.agent.trigger.rest;

import com.hr.agent.common.ApiResponse;
import com.hr.agent.common.HrUserContext;
import com.hr.agent.domain.policy.PolicyDocument;
import com.hr.agent.domain.skill.SkillDefinition;
import com.hr.agent.application.agent.AgentChatService;
import com.hr.agent.application.agent.GovernanceApplicationService;
import com.hr.agent.application.employee.EmployeeApplicationService;
import com.hr.agent.application.rag.RagApplicationService;
import com.hr.agent.application.skill.SkillOrchestrationService;
import com.hr.agent.trigger.dto.CurrentUserResolver;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** 人事系统 + Agent 治理 REST API（触发层）。所有阻塞型业务调用统一卸载到 boundedElastic。 */
@RestController
@RequestMapping("/api")
public class HrController {

    private final EmployeeApplicationService employeeService;
    private final RagApplicationService ragService;
    private final SkillOrchestrationService skillService;
    private final GovernanceApplicationService governanceService;
    private final AgentChatService chatService;
    private final CurrentUserResolver userResolver;

    public HrController(EmployeeApplicationService employeeService, RagApplicationService ragService,
                        SkillOrchestrationService skillService, GovernanceApplicationService governanceService,
                        AgentChatService chatService, CurrentUserResolver userResolver) {
        this.employeeService = employeeService;
        this.ragService = ragService;
        this.skillService = skillService;
        this.governanceService = governanceService;
        this.chatService = chatService;
        this.userResolver = userResolver;
    }

    private static <T> Mono<ApiResponse<T>> async(Supplier<T> supplier) {
        return Mono.fromSupplier(supplier).subscribeOn(Schedulers.boundedElastic()).map(ApiResponse::ok);
    }

    private static Mono<ApiResponse<Object>> asyncObj(Supplier<?> supplier) {
        return Mono.fromSupplier(() -> (Object) supplier.get())
                .subscribeOn(Schedulers.boundedElastic()).map(ApiResponse::ok);
    }

    private static Mono<ApiResponse<Object>> asyncUserObj(ServerWebExchange exchange,
                                                           CurrentUserResolver resolver,
                                                           java.util.function.Function<HrUserContext, ?> fn) {
        return resolver.resolve(exchange).flatMap(u -> asyncObj(() -> fn.apply(u)));
    }

    private static <T> Mono<ApiResponse<T>> asyncUser(ServerWebExchange exchange,
                                                       CurrentUserResolver resolver,
                                                       java.util.function.Function<HrUserContext, T> fn) {
        return resolver.resolve(exchange).flatMap(u -> async(() -> fn.apply(u)));
    }

    // ==================== 系统与 Agent 状态 ====================

    @GetMapping("/health")
    public Mono<ApiResponse<Map<String, Object>>> health() {
        return Mono.just(ApiResponse.ok(Map.of("status", "UP", "service", "hr-agentscope-platform")));
    }

    @GetMapping("/status")
    public Mono<ApiResponse<Map<String, Object>>> status() {
        return async(chatService::platformStatus);
    }

    @GetMapping("/agents")
    public Mono<ApiResponse<List<?>>> agents() {
        return async(chatService::runtimeInfo);
    }

    @GetMapping("/sessions")
    public Mono<ApiResponse<List<?>>> sessions(ServerWebExchange exchange) {
        return asyncUser(exchange, userResolver, chatService::sessions);
    }

    @DeleteMapping("/sessions/{id}")
    public Mono<ApiResponse<Void>> deleteSession(@PathVariable String id) {
        chatService.deleteSession(id);
        return Mono.just(ApiResponse.ok());
    }

    // ==================== 花名册 CRUD 与入转调离 ====================

    @GetMapping("/employees")
    public Mono<ApiResponse<Object>> employees(ServerWebExchange exchange,
                                          @RequestParam(defaultValue = "1") int page,
                                          @RequestParam(defaultValue = "20") int size,
                                          @RequestParam(required = false) String keyword,
                                          @RequestParam(required = false) String departmentId,
                                          @RequestParam(required = false) String status) {
        return asyncUserObj(exchange, userResolver,
                u -> employeeService.query(u, page, size, keyword, departmentId, status));
    }

    @GetMapping("/employees/{id}")
    public Mono<ApiResponse<Object>> employee(@PathVariable String id, ServerWebExchange exchange) {
        return asyncUser(exchange, userResolver, u -> employeeService.get(u, id));
    }

    @PostMapping("/employees")
    public Mono<ApiResponse<Object>> createEmployee(@RequestBody Map<String, Object> body, ServerWebExchange exchange) {
        return asyncUserObj(exchange, userResolver, u -> employeeService.create(u, body));
    }

    @PutMapping("/employees/{id}")
    public Mono<ApiResponse<Object>> updateEmployee(@PathVariable String id, @RequestBody Map<String, Object> body,
                                               ServerWebExchange exchange) {
        return asyncUser(exchange, userResolver, u -> employeeService.update(u, id, body));
    }

    @DeleteMapping("/employees/{id}")
    public Mono<ApiResponse<Object>> deleteEmployee(@PathVariable String id,
                                               @RequestParam(required = false) String reason,
                                               ServerWebExchange exchange) {
        return asyncUser(exchange, userResolver, u -> {
            employeeService.delete(u, id, reason);
            return Map.of("deleted", id);
        });
    }

    @PostMapping("/employees/{id}/regularize")
    public Mono<ApiResponse<Object>> regularize(@PathVariable String id, @RequestBody Map<String, Object> body,
                                           ServerWebExchange exchange) {
        return asyncUser(exchange, userResolver, u -> employeeService.regularize(u, id,
                str(body.get("regularDate")), str(body.get("reason"))));
    }

    @PostMapping("/employees/{id}/transfer")
    public Mono<ApiResponse<Object>> transfer(@PathVariable String id, @RequestBody Map<String, Object> body,
                                         ServerWebExchange exchange) {
        return asyncUser(exchange, userResolver, u -> employeeService.transfer(u, id, body));
    }

    @PostMapping("/employees/{id}/offboard")
    public Mono<ApiResponse<Object>> offboard(@PathVariable String id, @RequestBody Map<String, Object> body,
                                         ServerWebExchange exchange) {
        return asyncUser(exchange, userResolver, u -> employeeService.offboard(u, id,
                str(body.get("effectiveDate")), str(body.get("reason"))));
    }

    @GetMapping("/employees/{id}/history")
    public Mono<ApiResponse<Object>> history(@PathVariable String id) {
        return async(() -> employeeService.history(id));
    }

    @GetMapping("/events/recent")
    public Mono<ApiResponse<Object>> recentEvents(@RequestParam(defaultValue = "30") int limit) {
        return asyncObj(() -> employeeService.recentEvents(limit));
    }

    @GetMapping("/stats")
    public Mono<ApiResponse<Object>> stats() {
        return asyncObj(employeeService::stats);
    }

    // ==================== 拓展人事场景 ====================

    @GetMapping("/extended/{kind}")
    public Mono<ApiResponse<Object>> extended(@PathVariable String kind, ServerWebExchange exchange,
                                         @RequestParam(required = false) String employeeId,
                                         @RequestParam(required = false) String status) {
        return asyncUser(exchange, userResolver,
                u -> employeeService.extended(u, kind, employeeId, status));
    }

    @PostMapping("/extended/{kind}")
    public Mono<ApiResponse<Object>> createExtended(@PathVariable String kind, @RequestBody Map<String, Object> body,
                                               ServerWebExchange exchange) {
        return asyncUser(exchange, userResolver, u -> employeeService.createExtended(u, kind, body));
    }

    // ==================== RAG 制度知识库 ====================

    @GetMapping("/rag/status")
    public Mono<ApiResponse<Object>> ragStatus() {
        return asyncObj(ragService::status);
    }

    @GetMapping("/rag/policies")
    public Mono<ApiResponse<List<PolicyDocument>>> policies() {
        return async(ragService::listPolicies);
    }

    @PostMapping("/rag/policies")
    public Mono<ApiResponse<PolicyDocument>> savePolicy(@RequestBody Map<String, Object> body,
                                                        ServerWebExchange exchange) {
        return asyncUser(exchange, userResolver, u -> ragService.savePolicy(u, body));
    }

    @DeleteMapping("/rag/policies/{id}")
    public Mono<ApiResponse<Object>> deletePolicy(@PathVariable String id, ServerWebExchange exchange) {
        return asyncUser(exchange, userResolver, u -> Map.of("deleted", ragService.deletePolicy(u, id)));
    }

    @PostMapping("/rag/retrieve")
    public Mono<ApiResponse<Object>> retrieve(@RequestBody Map<String, Object> body) {
        String query = str(body.get("query"));
        int limit = body.get("limit") == null ? 3 : Integer.parseInt(String.valueOf(body.get("limit")));
        return asyncObj(() -> ragService.retrieve(query, limit));
    }

    // ==================== Skill 目录与治理 ====================

    @GetMapping("/skills")
    public Mono<ApiResponse<List<SkillDefinition>>> skills(ServerWebExchange exchange) {
        return asyncUser(exchange, userResolver, skillService::listSkills);
    }

    @PostMapping("/skills")
    public Mono<ApiResponse<SkillDefinition>> saveSkill(@RequestBody Map<String, Object> body) {
        SkillDefinition def = new SkillDefinition(
                str(body.get("id")), str(body.get("name")), str(body.get("description")),
                str(body.get("category")), List.of(), str(body.get("permissionRequired")));
        return async(() -> skillService.saveSkill(def));
    }

    @GetMapping("/skills/executions")
    public Mono<ApiResponse<Object>> skillExecutions(ServerWebExchange exchange) {
        return asyncUserObj(exchange, userResolver, skillService::executions);
    }

    // ==================== 权限与审计 ====================

    @GetMapping("/permissions")
    public Mono<ApiResponse<Object>> permissions(@RequestParam(required = false) String roleCode) {
        return asyncObj(() -> governanceService.policies(roleCode));
    }

    @PostMapping("/permissions")
    public Mono<ApiResponse<Object>> savePermission(@RequestBody Map<String, Object> body, ServerWebExchange exchange) {
        return asyncUserObj(exchange, userResolver, u -> governanceService.savePolicy(u,
                str(body.get("id")), str(body.get("roleCode")), str(body.get("toolName")),
                str(body.get("decision")), str(body.get("ruleContent")), str(body.get("description"))));
    }

    @DeleteMapping("/permissions/{id}")
    public Mono<ApiResponse<Object>> deletePermission(@PathVariable String id, ServerWebExchange exchange) {
        return asyncUser(exchange, userResolver, u -> Map.of("deleted", governanceService.deletePolicy(u, id)));
    }

    @GetMapping("/permissions/explain")
    public Mono<ApiResponse<Object>> explainPermission(@RequestParam String tool, ServerWebExchange exchange) {
        return asyncUserObj(exchange, userResolver, u -> governanceService.explain(u, tool));
    }

    @GetMapping("/audits")
    public Mono<ApiResponse<Object>> audits(@RequestParam(required = false) String sessionId,
                                       @RequestParam(required = false) String toolName,
                                       @RequestParam(defaultValue = "50") int limit) {
        return asyncObj(() -> governanceService.audits(sessionId, toolName, limit));
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }
}
