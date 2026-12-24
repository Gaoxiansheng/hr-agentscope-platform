package com.hr.agent.trigger.sse;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hr.agent.application.agent.AgentChatService;
import com.hr.agent.application.agent.MultiAgentCollaborationService;
import com.hr.agent.application.skill.SkillOrchestrationService;
import com.hr.agent.common.ApiResponse;
import com.hr.agent.common.HrUserContext;
import com.hr.agent.infrastructure.agentscope.config.AgentScopeProperties;
import com.hr.agent.infrastructure.agentscope.event.AuditEventBus;
import com.hr.agent.trigger.dto.CurrentUserResolver;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Map;

/** SSE 流式接口：Agent 对话、人工确认、多智能体协作、Skill 编排、平台事件总线。 */
@RestController
@RequestMapping("/api")
public class ChatSseController {

    private final AgentChatService chatService;
    private final MultiAgentCollaborationService collaborationService;
    private final SkillOrchestrationService skillService;
    private final AuditEventBus eventBus;
    private final CurrentUserResolver userResolver;
    private final ObjectMapper mapper;
    private final AgentScopeProperties properties;

    public ChatSseController(AgentChatService chatService, MultiAgentCollaborationService collaborationService,
                             SkillOrchestrationService skillService, AuditEventBus eventBus,
                             CurrentUserResolver userResolver, ObjectMapper mapper, AgentScopeProperties properties) {
        this.chatService = chatService;
        this.collaborationService = collaborationService;
        this.skillService = skillService;
        this.eventBus = eventBus;
        this.userResolver = userResolver;
        this.mapper = mapper;
        this.properties = properties;
    }

    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> chatStream(
            @RequestBody Map<String, Object> body, ServerWebExchange exchange) {
        HrUserContext user = userResolver.fromBody(body);
        String mode = str(body.get("mode"));
        String agentId = str(body.get("agentId"));
        String sessionId = str(body.get("sessionId"));
        String message = str(body.get("message"));
        Flux<Map<String, Object>> events = chatService.stream(mode, agentId, sessionId, user, message);
        return toSse(withHeartbeat(events));
    }

    @PostMapping(value = "/chat/confirm", produces = MediaType.APPLICATION_JSON_VALUE)
    public Mono<ApiResponse<?>> confirm(@RequestBody Map<String, Object> body, ServerWebExchange exchange) {
        HrUserContext user = userResolver.fromBody(body);
        return chatService.confirm(str(body.get("sessionId")), str(body.get("replyId")),
                Boolean.TRUE.equals(body.get("approved")), user).map(ApiResponse::ok);
    }

    @PostMapping("/chat/interrupt")
    public Mono<ApiResponse<?>> interrupt(@RequestBody Map<String, Object> body) {
        HrUserContext user = userResolver.fromBody(body);
        chatService.interrupt(str(body.get("sessionId")), user);
        return Mono.just(ApiResponse.ok(Map.of("interrupted", true)));
    }

    @GetMapping("/chat/pending")
    public Mono<ApiResponse<?>> pending(@RequestParam(required = false) String sessionId) {
        return Mono.just(ApiResponse.ok(chatService.pendingConfirm(sessionId)));
    }

    @PostMapping(value = "/collaborate/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> collaborateStream(
            @RequestBody Map<String, Object> body, ServerWebExchange exchange) {
        HrUserContext user = userResolver.fromBody(body);
        String task = str(body.get("task"));
        String sessionId = str(body.get("sessionId"));
        if (sessionId.isBlank()) sessionId = "collab-" + System.currentTimeMillis();
        return toSse(withHeartbeat(collaborationService.collaborate(task, user, sessionId)));
    }

    @PostMapping(value = "/skills/{skillId}/execute/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> executeSkill(
            @PathVariable String skillId, @RequestBody(required = false) Map<String, Object> body,
            ServerWebExchange exchange) {
        HrUserContext user = userResolver.fromBody(body);
        String sessionId = body == null ? "" : str(body.get("sessionId"));
        Map<String, Object> params = body == null ? Map.of() : body;
        return toSse(withHeartbeat(skillService.execute(skillId, user, sessionId, params)));
    }

    @GetMapping(value = "/events/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> eventStream() {
        return toSse(withHeartbeat(eventBus.stream()));
    }

    private Flux<Map<String, Object>> withHeartbeat(Flux<Map<String, Object>> source) {
        long seconds = Math.max(5, properties.sse().heartbeatSeconds());
        reactor.core.publisher.Sinks.Empty<Void> done = reactor.core.publisher.Sinks.empty();
        Flux<Map<String, Object>> boundedSource = source
                .doOnComplete(() -> done.tryEmitEmpty())
                .doOnError(err -> done.tryEmitError(err));
        Flux<Map<String, Object>> heartbeat = Flux.interval(Duration.ofSeconds(seconds))
                .map(i -> Map.<String, Object>of("type", "HEARTBEAT", "timestamp", System.currentTimeMillis()))
                .takeUntilOther(done.asMono());
        return Flux.merge(boundedSource, heartbeat);
    }

    private Flux<ServerSentEvent<String>> toSse(
            Flux<Map<String, Object>> events) {
        return events.map(event -> {
            String type = String.valueOf(event.getOrDefault("type", "MESSAGE"));
            try {
                return ServerSentEvent
                        .builder(mapper.writeValueAsString(event))
                        .event(type)
                        .id(String.valueOf(event.getOrDefault("timestamp", System.currentTimeMillis())))
                        .build();
            } catch (Exception ex) {
                return ServerSentEvent
                        .builder("{\"type\":\"ERROR\",\"data\":{\"message\":\"序列化失败\"}}")
                        .event("ERROR").build();
            }
        });
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
