package com.hr.agent.infrastructure.agentscope.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hr.agent.domain.agent.AgentDomainModels.AgentGovernanceRepository;
import com.hr.agent.domain.agent.PermissionDomainService;
import com.hr.agent.infrastructure.agentscope.event.AuditEventBus;
import com.hr.agent.infrastructure.agentscope.mcp.McpRegistry;
import com.hr.agent.infrastructure.agentscope.permission.ConfirmationService;
import com.hr.agent.infrastructure.agentscope.permission.HrSecuredAgentTool;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.ToolGroup;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.ToolkitConfig;
import io.agentscope.core.tool.builtin.TodoTools;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 统一 Toolkit 装配：@Tool 注解工具 + 安全装饰器 + ToolGroup + SkillToolGroup + MCP + 内置 TodoTools。
 */
@Component
public class HrToolkitFactory {

    private final HrTools hrTools;
    private final PermissionDomainService permissionService;
    private final AgentGovernanceRepository governanceRepository;
    private final ConfirmationService confirmationService;
    private final AuditEventBus eventBus;
    private final McpRegistry mcpRegistry;
    private final ObjectMapper mapper;

    public HrToolkitFactory(HrTools hrTools, PermissionDomainService permissionService,
                            AgentGovernanceRepository governanceRepository,
                            ConfirmationService confirmationService, AuditEventBus eventBus,
                            McpRegistry mcpRegistry, ObjectMapper mapper) {
        this.hrTools = hrTools;
        this.permissionService = permissionService;
        this.governanceRepository = governanceRepository;
        this.confirmationService = confirmationService;
        this.eventBus = eventBus;
        this.mcpRegistry = mcpRegistry;
        this.mapper = mapper;
    }

    public Toolkit create() {
        Toolkit toolkit = new Toolkit(ToolkitConfig.builder().parallel(true).build());
        toolkit.registerTool(hrTools);
        toolkit.registerTool(new TodoTools());
        secureRegisteredTools(toolkit);

        // ToolGroup：按需披露，配合 enableMetaTool(true) 让模型通过 reset_tools 切换
        ToolGroup roster = ToolGroup.builder().name("hr-roster").description("花名册与组织架构查询工具").active(true).build();
        List.of("hr_employee_query", "hr_employee_get", "hr_roster_stats", "hr_department_list")
                .forEach(roster::addTool);
        toolkit.registerToolGroup(roster);

        ToolGroup lifecycle = ToolGroup.builder().name("hr-lifecycle").description("入职、转正、调岗、离职与档案变更工具").active(true).build();
        List.of("hr_employee_create", "hr_employee_update", "hr_employee_delete", "hr_onboarding",
                "hr_regularization", "hr_transfer", "hr_offboarding", "hr_employment_history")
                .forEach(lifecycle::addTool);
        toolkit.registerToolGroup(lifecycle);

        ToolGroup extended = ToolGroup.builder().name("hr-extended").description("招聘、考勤、绩效、培训、薪酬与审计拓展工具").active(false).build();
        List.of("hr_candidate_list", "hr_leave_list", "hr_leave_apply", "hr_performance_list",
                "hr_training_list", "hr_training_create", "hr_salary_summary",
                "hr_audit_query", "hr_skill_catalog", "hr_policy_retrieve")
                .forEach(extended::addTool);
        toolkit.registerToolGroup(extended);

        // 与 Skill "compliance-audit" 绑定的工具组：加载该 skill 时自动激活
        toolkit.createSkillToolGroup("compliance-tools", "月度合规审计专用工具", false, "compliance-audit");
        toolkit.addToolToGroup("compliance-tools", "hr_audit_query");
        toolkit.addToolToGroup("compliance-tools", "hr_salary_summary");

        mcpRegistry.registerTo(toolkit);
        return toolkit;
    }

    /** 用 HrSecuredAgentTool 包装所有 @Tool 方法，实现权限/审计/脱敏横切。 */
    private void secureRegisteredTools(Toolkit toolkit) {
        for (String name : List.copyOf(toolkit.getToolNames())) {
            if (!name.startsWith("hr_")) continue;
            AgentTool original = toolkit.getTool(name);
            if (!(original instanceof ToolBase base)) continue;
            toolkit.removeTool(name);
            toolkit.registerAgentTool(new HrSecuredAgentTool(base, permissionService,
                    governanceRepository, confirmationService, eventBus, mapper));
        }
    }
}
