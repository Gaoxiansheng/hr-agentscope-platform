package com.hr.agent.infrastructure.agentscope.config;

import com.hr.agent.domain.skill.SkillDefinitionRepository;
import com.hr.agent.infrastructure.agentscope.event.AuditEventBus;
import com.hr.agent.infrastructure.agentscope.event.AuditMiddleware;
import com.hr.agent.infrastructure.agentscope.memory.AgentRuntimeConfig;
import com.hr.agent.infrastructure.agentscope.skill.MysqlSkillRepository;
import com.hr.agent.infrastructure.agentscope.tool.HrToolkitFactory;
import com.hr.agent.infrastructure.rag.HrKnowledgeBase;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.model.Model;
import io.agentscope.core.rag.RAGMode;
import io.agentscope.core.rag.model.RetrieveConfig;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.subagent.SubagentDeclaration;
import io.agentscope.harness.agent.subagent.WorkspaceMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/**
 * AgentScope Java 2.0 工厂：同时构建完整的 ReActAgent 与 HarnessAgent 两套架构。
 * - ReActAgent：裸推理内核 + Agentic RAG + 工具 + 状态持久化 + 权限 + 中间件（hr-analyst）
 * - HarnessAgent：工作区 + 双层记忆 + 压缩 + Skill + Subagent + Plan Mode + Gateway（hr-orchestrator 等）
 */
@Component
@org.springframework.context.annotation.DependsOn("workspaceInitializer")
public class AgentFactory {

    private static final Logger log = LoggerFactory.getLogger(AgentFactory.class);

    public static final String ORCHESTRATOR = "hr-orchestrator";
    public static final String ROSTER_CLERK = "hr-roster-clerk";
    public static final String POLICY_ADVISOR = "hr-policy-advisor";
    public static final String COMPLIANCE_AUDITOR = "hr-compliance-auditor";
    public static final String REACT_ANALYST = "hr-react-analyst";

    private final AgentScopeProperties properties;
    private final AgentRuntimeConfig runtimeConfig;
    private final HrToolkitFactory toolkitFactory;
    private final HrKnowledgeBase knowledgeBase;
    private final SkillDefinitionRepository skillRepository;
    private final AuditEventBus eventBus;
    private ReActAgent reactAgent;
    private HarnessAgent orchestrator;

    public AgentFactory(AgentScopeProperties properties, AgentRuntimeConfig runtimeConfig,
                        HrToolkitFactory toolkitFactory, HrKnowledgeBase knowledgeBase,
                        SkillDefinitionRepository skillRepository, AuditEventBus eventBus) {
        this.properties = properties;
        this.runtimeConfig = runtimeConfig;
        this.toolkitFactory = toolkitFactory;
        this.knowledgeBase = knowledgeBase;
        this.skillRepository = skillRepository;
        this.eventBus = eventBus;
    }

    /** 完整 ReActAgent（推理 → 工具 → 观察循环）+ Agentic RAG 模式。 */
    public ReActAgent buildReactAgent() {
        if (reactAgent != null) return reactAgent;
        var toolkit = toolkitFactory.create();
        ReActAgent agent = ReActAgent.builder()
                .name(REACT_ANALYST)
                .description("人事数据分析 ReActAgent：裸 ReAct 推理内核 + Agentic RAG + 工具调用")
                .sysPrompt("""
                        你是人事数据分析专家，运行在 AgentScope ReActAgent 内核之上。
                        需要制度条款时主动调用 retrieve_knowledge 或 hr_policy_retrieve；
                        需要人事数据时调用 hr_* 工具；禁止编造数据，输出简明中文结论。
                        """)
                .model(resolveModel("react:" + properties.agentscope().primaryModel()))
                .toolkit(toolkit)
                .maxIters(properties.agentscope().maxIters())
                .maxRetries(properties.agentscope().maxRetries())
                .fallbackModel(resolveModel("react:" + properties.agentscope().fallbackModel()))
                .stateStore(runtimeConfig.stateStore())
                .permissionContext(runtimeConfig.permissionContext("BYPASS"))
                .middleware(new AuditMiddleware(eventBus, REACT_ANALYST))
                .knowledge(knowledgeBase.knowledge())
                .ragMode(RAGMode.AGENTIC)
                .retrieveConfig(RetrieveConfig.builder().limit(3).scoreThreshold(0.0).build())
                .enableMetaTool(true)
                .enableTaskList()
                .build();
        this.reactAgent = agent;
        log.info("[ReActAgent] {} 构建完成，工具数={}, RAG=AGENTIC({})",
                REACT_ANALYST, toolkit.getToolNames().size(), knowledgeBase.backend());
        return agent;
    }

    /** 主 HarnessAgent：工作区人格 + 双层记忆 + 压缩 + Skill + 子Agent + Plan Mode。 */
    public HarnessAgent buildOrchestrator() {
        if (orchestrator != null) return orchestrator;
        Path workspace = Paths.get(properties.workspace().path()).toAbsolutePath();
        var toolkit = toolkitFactory.create();
        var builder = HarnessAgent.builder()
                .name(ORCHESTRATOR)
                .agentId(ORCHESTRATOR)
                .description("人事总控 HarnessAgent：负责意图路由、复杂任务编排、Skill 与多智能体协作")
                .sysPrompt("""
                        你是人事系统总控智能体（HarnessAgent）。
                        依据 AGENTS.md 的行为约定工作，优先通过工具获取真实数据；
                        复杂流程可加载 workspace/skills 中的 SKILL.md，或调用 agent_spawn 委派子 Agent。
                        回答使用简体中文，敏感操作必须走人工确认。
                        """)
                .model(resolveModel(properties.agentscope().primaryModel()))
                .modelResolver(this::resolveModel)
                .toolkit(toolkit)
                .workspace(workspace)
                .additionalContextFile("knowledge/KNOWLEDGE.md")
                .maxContextTokens(8000)
                .compaction(runtimeConfig.compactionConfig())
                .memory(runtimeConfig.memoryConfig())
                .toolResultEviction(runtimeConfig.evictionConfig())
                .stateStore(runtimeConfig.stateStore())
                .permissionContext(runtimeConfig.permissionContext("BYPASS"))
                .skillRepository(new MysqlSkillRepository(skillRepository))
                .enableSkillManageTool(true)
                .enablePlanMode()
                .enableMetaTool(true)
                .enableTaskList()
                .maxIters(properties.agentscope().maxIters())
                .maxRetries(properties.agentscope().maxRetries())
                .fallbackModel(resolveModel(properties.agentscope().fallbackModel()))
                .middleware(new AuditMiddleware(eventBus, ORCHESTRATOR))
                .subagents(subagentDeclarations());
        this.orchestrator = builder.build();
        log.info("[HarnessAgent] {} 构建完成，workspace={}，工具数={}, stateStore={}",
                ORCHESTRATOR, workspace, toolkit.getToolNames().size(), runtimeConfig.stateStoreName());
        return orchestrator;
    }

    /** Gateway 路由用角色 Agent（共享工作区与状态存储，按角色裁剪系统提示词）。 */
    public HarnessAgent buildRoleAgent(String id, String description, String sysPrompt) {
        Path workspace = Paths.get(properties.workspace().path()).toAbsolutePath();
        var builder = HarnessAgent.builder()
                .name(id)
                .agentId(id)
                .description(description)
                .sysPrompt(sysPrompt)
                .model(resolveModel(properties.agentscope().primaryModel()))
                .modelResolver(this::resolveModel)
                .toolkit(toolkitFactory.create())
                .workspace(workspace)
                .compaction(runtimeConfig.compactionConfig())
                .memory(runtimeConfig.memoryConfig())
                .toolResultEviction(runtimeConfig.evictionConfig())
                .stateStore(runtimeConfig.stateStore())
                .permissionContext(runtimeConfig.permissionContext("BYPASS"))
                .disableSubagents()
                .enableMetaTool(true)
                .maxIters(properties.agentscope().maxIters())
                .middleware(new AuditMiddleware(eventBus, id));
        return builder.build();
    }

    public List<SubagentDeclaration> subagentDeclarations() {
        return List.of(
                SubagentDeclaration.builder()
                        .name(ROSTER_CLERK)
                        .description("花名册专员：人员增删改查、入转调离与统计报表")
                        .workspaceMode(WorkspaceMode.SHARED)
                        .inlineAgentsBody("你是花名册专员，严格依据 MySQL 数据回答，写操作保留前后快照。")
                        .tools(List.of("hr_employee_query", "hr_employee_get", "hr_roster_stats",
                                "hr_onboarding", "hr_regularization", "hr_transfer", "hr_offboarding",
                                "hr_employee_create", "hr_employee_update", "hr_employee_delete",
                                "hr_employment_history"))
                        .exposeToUser(true)
                        .build(),
                SubagentDeclaration.builder()
                        .name(POLICY_ADVISOR)
                        .description("制度顾问：RAG 制度检索与合规问答，只读")
                        .workspaceMode(WorkspaceMode.ISOLATED)
                        .inlineAgentsBody("你是人事制度顾问，回答必须引用 hr_policy_retrieve 检索到的制度原文。")
                        .tools(List.of("hr_policy_retrieve", "hr_department_list", "hr_roster_stats"))
                        .exposeToUser(true)
                        .build(),
                SubagentDeclaration.builder()
                        .name(COMPLIANCE_AUDITOR)
                        .description("合规审计员：权限决策审计、高风险调用核查，只读")
                        .workspaceMode(WorkspaceMode.ISOLATED)
                        .inlineAgentsBody("你是人事合规审计员，按风险等级输出合规清单，只读运行。")
                        .tools(List.of("hr_audit_query", "hr_employee_query", "hr_roster_stats", "hr_salary_summary"))
                        .exposeToUser(true)
                        .build()
        );
    }

    /** 有真实 API Key 时返回 null，让 ModelRegistry 解析 provider:model；否则使用本地演示模型。 */
    public Model resolveModel(String spec) {
        if (spec == null || spec.isBlank()) return null;
        String lower = spec.toLowerCase();
        if (lower.startsWith("dashscope:") && envPresent("DASHSCOPE_API_KEY")) return null;
        if (lower.startsWith("openai:") && envPresent("OPENAI_API_KEY")) return null;
        if (lower.startsWith("deepseek:") && envPresent("DEEPSEEK_API_KEY")) return null;
        if (lower.startsWith("anthropic:") && envPresent("ANTHROPIC_API_KEY")) return null;
        if (lower.startsWith("ollama:")) return null;
        return new LocalDemoModel(spec);
    }

    private static boolean envPresent(String key) {
        String v = System.getenv(key);
        return v != null && !v.isBlank();
    }

    public String modelLabel() {
        return envPresent("DASHSCOPE_API_KEY") || envPresent("OPENAI_API_KEY")
                || envPresent("DEEPSEEK_API_KEY") || envPresent("ANTHROPIC_API_KEY")
                ? properties.agentscope().primaryModel()
                : "local-demo-model (离线规则推理，配置 DASHSCOPE_API_KEY 切换真实 LLM)";
    }
}
