package com.hr.agent.application.skill;

import com.hr.agent.common.BizException;
import com.hr.agent.common.HrUserContext;
import com.hr.agent.domain.agent.AgentDomainModels.AgentGovernanceRepository;
import com.hr.agent.domain.agent.AgentDomainModels.Decision;
import com.hr.agent.domain.agent.PermissionDomainService;
import com.hr.agent.domain.skill.SkillDefinition;
import com.hr.agent.domain.skill.SkillDefinitionRepository;
import com.hr.agent.domain.skill.SkillExecution;
import com.hr.agent.domain.skill.SkillExecutionRepository;
import com.hr.agent.infrastructure.agentscope.tool.HrToolkitFactory;
import com.hr.agent.infrastructure.persistence.Ids;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.ToolCallParam;
import io.agentscope.core.tool.Toolkit;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Skill 编排引擎：按 SkillDefinition 的步骤 DAG 顺序执行，复用 AgentScope Toolkit 的安全工具链，
 * 并将每一步的输入/输出/权限决策以 SSE 事件实时推送给前端。
 */
@Service
public class SkillOrchestrationService {

    private final SkillDefinitionRepository definitionRepository;
    private final SkillExecutionRepository executionRepository;
    private final PermissionDomainService permissionService;
    private final AgentGovernanceRepository governanceRepository;
    private final Toolkit toolkit;

    public SkillOrchestrationService(SkillDefinitionRepository definitionRepository,
                                     SkillExecutionRepository executionRepository,
                                     PermissionDomainService permissionService,
                                     AgentGovernanceRepository governanceRepository,
                                     HrToolkitFactory toolkitFactory) {
        this.definitionRepository = definitionRepository;
        this.executionRepository = executionRepository;
        this.permissionService = permissionService;
        this.governanceRepository = governanceRepository;
        this.toolkit = toolkitFactory.create();
    }

    public List<SkillDefinition> listSkills(HrUserContext user) {
        return definitionRepository.findAll(true).stream()
                .filter(s -> user.can(s.getPermissionRequired()))
                .toList();
    }

    public SkillDefinition getSkill(String skillId) {
        return definitionRepository.findById(skillId)
                .orElseThrow(() -> BizException.notFound("Skill 不存在: " + skillId));
    }

    public SkillDefinition saveSkill(SkillDefinition definition) {
        return definitionRepository.save(definition);
    }

    public List<SkillExecution> executions(HrUserContext user) {
        return executionRepository.findRecent(user.userId(), 30);
    }

    /** SSE 流式执行 Skill 编排步骤。 */
    public Flux<Map<String, Object>> execute(String skillId, HrUserContext user, String sessionId,
                                             Map<String, Object> params) {
        SkillDefinition skill = getSkill(skillId);
        if (!skill.isEnabled()) throw BizException.badRequest("Skill 已禁用: " + skillId);
        if (!user.can(skill.getPermissionRequired())) {
            throw BizException.forbidden("缺少执行 Skill 所需权限: " + skill.getPermissionRequired());
        }
        SkillExecution execution = SkillExecution.start(Ids.next("SKX"), skillId, sessionId, user.userId());
        executionRepository.save(execution);
        Map<String, Object> shared = new LinkedHashMap<>(params == null ? Map.of() : params);

        return Flux.<Map<String, Object>>create(sink -> {
            List<Map<String, Object>> results = new ArrayList<>();
            emit(sink, "SKILL_STEP", Map.of("executionId", execution.getId(), "skillId", skillId,
                    "skillName", skill.getName(), "status", "STARTED", "totalSteps", skill.getSteps().size()));
            try {
                for (SkillDefinition.SkillStep step : skill.getSteps()) {
                    Map<String, Object> stepInput = filterInput(step.tool(), shared);
                    var verdict = permissionService.decide(user, step.tool(), stepInput);
                    if (verdict.decision() == Decision.DENY) {
                        Map<String, Object> denied = Map.of("executionId", execution.getId(),
                                "step", step.name(), "tool", step.tool(), "status", "DENIED",
                                "reason", verdict.reason());
                        emit(sink, "SKILL_STEP", denied);
                        if (step.required()) {
                            throw BizException.forbidden("Skill 步骤被权限拒绝: " + verdict.reason());
                        }
                        continue;
                    }
                    emit(sink, "SKILL_STEP", Map.of("executionId", execution.getId(),
                            "step", step.name(), "tool", step.tool(), "status", "RUNNING",
                            "description", step.description() == null ? "" : step.description()));

                    AgentTool tool = toolkit.getTool(step.tool());
                    if (tool == null) {
                        throw BizException.notFound("Skill 步骤引用的工具未注册: " + step.tool());
                    }
                    RuntimeContext rc = RuntimeContext.builder()
                            .userId(user.userId())
                            .sessionId(sessionId)
                            .put(HrUserContext.class, user)
                            .build();
                    ToolCallParam callParam = ToolCallParam.builder()
                            .toolUseBlock(new ToolUseBlock("skill_" + Ids.next("CALL"), step.tool(), stepInput))
                            .input(stepInput)
                            .runtimeContext(rc)
                            .build();
                    ToolResultBlock result = tool.callAsync(callParam).block();
                    String output = extractText(result);
                    Map<String, Object> stepResult = new LinkedHashMap<>();
                    stepResult.put("executionId", execution.getId());
                    stepResult.put("step", step.name());
                    stepResult.put("tool", step.tool());
                    stepResult.put("status", "SUCCESS");
                    stepResult.put("output", output.length() > 2000 ? output.substring(0, 2000) : output);
                    results.add(stepResult);
                    emit(sink, "SKILL_STEP", stepResult);
                    execution.setCurrentStep(step.name());
                    executionRepository.save(execution);
                }
                execution.setStatus("SUCCESS");
                execution.setResultJson("{\"steps\":" + results.size() + "}");
                executionRepository.save(execution);
                emit(sink, "DONE", Map.of("executionId", execution.getId(), "status", "SUCCESS", "steps", results.size()));
                sink.complete();
            } catch (Exception ex) {
                org.slf4j.LoggerFactory.getLogger(SkillOrchestrationService.class)
                        .error("[Skill] 执行失败: {}", skillId, ex);
                String message = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
                execution.setStatus("FAILED");
                execution.setResultJson("{\"error\":\"" + message.replace("\"", "'") + "\"}");
                executionRepository.save(execution);
                emit(sink, "ERROR", Map.of("executionId", execution.getId(), "message", message));
                sink.complete();
            }
        }).subscribeOn(reactor.core.scheduler.Schedulers.boundedElastic());
    }

    private Map<String, Object> filterInput(String toolName, Map<String, Object> shared) {
        AgentTool tool = toolkit.getTool(toolName);
        Map<String, Object> filtered = new LinkedHashMap<>();
        if (tool != null && tool.getParameters() != null && tool.getParameters().get("properties") instanceof Map<?, ?> props) {
            for (Object key : props.keySet()) {
                if (shared.containsKey(String.valueOf(key))) {
                    filtered.put(String.valueOf(key), shared.get(String.valueOf(key)));
                }
            }
        } else {
            filtered.putAll(shared);
        }
        return filtered;
    }

    private static void emit(reactor.core.publisher.FluxSink<Map<String, Object>> sink,
                             String type, Map<String, Object> payload) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", type);
        event.put("timestamp", System.currentTimeMillis());
        event.put("data", payload);
        sink.next(event);
    }

    private static String extractText(ToolResultBlock block) {
        if (block == null || block.getOutput() == null) return "";
        StringBuilder sb = new StringBuilder();
        for (var c : block.getOutput()) {
            if (c instanceof TextBlock tb) sb.append(tb.getText());
        }
        return sb.toString();
    }
}
