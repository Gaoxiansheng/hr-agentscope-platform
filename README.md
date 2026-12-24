# HR AgentScope Platform · 人事智能体平台

<p align="center">
  <b>基于 AgentScope Java 2.0.5 + Spring Boot 3.5 + DDD 六层架构的企业级人事 AI Agent 工程</b><br/>
  ReActAgent · HarnessAgent · GraphAgent · LoopAgent · Agent Gateway · RAG · MCP · Skill · 三态权限 · 原生 HITL · SSE 流式
</p>

<p align="center">
  <img alt="Java" src="https://img.shields.io/badge/Java-17-ED8B00?logo=openjdk&logoColor=white"/>
  <img alt="Spring Boot" src="https://img.shields.io/badge/Spring%20Boot-3.5.6-6DB33F?logo=springboot&logoColor=white"/>
  <img alt="AgentScope" src="https://img.shields.io/badge/AgentScope%20Java-2.0.5-6C47FF"/>
  <img alt="WebFlux" src="https://img.shields.io/badge/WebFlux-Netty%20%2B%20SSE-0EA5E9"/>
  <img alt="DDD" src="https://img.shields.io/badge/Architecture-DDD%20%C2%B7%206%20Modules-0F766E"/>
  <img alt="MySQL" src="https://img.shields.io/badge/MySQL-8.4-4479A1?logo=mysql&logoColor=white"/>
  <img alt="Redis" src="https://img.shields.io/badge/Redis-7.4-DC382D?logo=redis&logoColor=white"/>
  <img alt="Qdrant" src="https://img.shields.io/badge/Qdrant-1.15-DC244C"/>
  <img alt="License" src="https://img.shields.io/badge/License-MIT-green"/>
</p>

---

## 📖 项目简介

**HR AgentScope Platform** 是一个把 **AgentScope Java 2.0.5 的核心能力**完整落地到真实业务场景（人事系统）的工程：花名册管理、入转调离、制度 RAG 问答、Skill 编排、多智能体协作、权限治理与原生人工审批（HITL）。

它不是 Demo 拼图，而是一套**可运行、可审计、可扩展**的 Agent 平台参考实现：

- **开箱即用**：内置 H2 内存库、离线规则模型 `LocalDemoModel`、本地哈希向量引擎 `LocalHashEmbeddingModel`，**零 API Key、零外部依赖**即可一条命令启动并跑通全部链路；
- **生产可切**：配置环境变量即可切换 Qwen / OpenAI 真实大模型，以及 MySQL、Redis、Qdrant 与真实 MCP Server；
- **全链路流式**：WebFlux + SSE 推送类型化事件，前端零构建（原生 HTML/CSS/JS）实时渲染推理、工具调用、编排拓扑与审批交互；
- **治理内建**：RBAC 三态权限（ALLOW / ASK / DENY）+ 工具调用审计 + AgentScope 原生 HITL 暂停/恢复 + 前后快照异动流水。

> 以下界面截图均来自本系统真实运行页面（存放于 `docs/screenshots/`）。

---

## 🖼️ 界面预览

| 智能体对话工作台 | 花名册管理 |
|---|---|
| ![智能体对话](docs/screenshots/01-chat.png) | ![花名册管理](docs/screenshots/02-roster.png) |
| **入转调离** | **Skill 编排** |
| ![入转调离](docs/screenshots/03-lifecycle.png) | ![Skill 编排](docs/screenshots/04-skill-orchestration.png) |
| **RAG 制度库** | **权限与审计** |
| ![RAG 制度库](docs/screenshots/05-rag-knowledge.png) | ![权限与审计](docs/screenshots/06-permission-audit.png) |
| **架构与状态总览** | **GraphAgent 图拓扑 · LoopAgent 循环拓扑** |
| ![架构与状态](docs/screenshots/07-architecture-overview.png) | ![编排拓扑](docs/screenshots/08-orchestration-topology.png) |
| **已注册 Agent 注册表（Gateway 路由 + 编排智能体）** | **对话气泡内的执行过程折叠面板** |
| ![Agent 注册表](docs/screenshots/09-agent-registry.png) | 工具调用默认折叠为一行「执行过程 · N 个工具调用」摘要，点击展开可见中文工具名、状态与格式化结果 |

---

## ✨ 核心亮点

### 1. 四类 Agent 内核 + 两大编排原语

| 架构 | 说明 | 实现 |
|---|---|---|
| **ReActAgent** | 推理 → 工具 → 观察主循环，`RAGMode.AGENTIC` + 状态持久化 + 权限上下文 + 审计 Middleware + MetaTool / TaskList | `AgentFactory.buildReactAgent()` |
| **HarnessAgent** | 工程化 Agent 运行时：Workspace、双层记忆、上下文压缩、大结果卸载、Skill、Subagent、Plan Mode、Gateway | `AgentFactory.buildOrchestrator()` / `buildRoleAgent()` |
| **GraphAgent**（继承 `AgentBase`） | 有向图编排：节点（router / tool / agent / render）+ 条件边 + 共享 `GraphContext` + 环路上限 + 中断标记 | `orchestration/GraphAgent.java` |
| **LoopAgent**（继承 `AgentBase`） | 迭代环编排：多轮「生成 → 质量门禁评估 → 定向修订 → 复评」，直到通过或达到最大轮次 | `orchestration/LoopAgent.java` |
| **Agent Gateway** | `GatewayBootstrap` + `ChatUiChannel`，统一路由 4 个角色 Agent，per-session 排队、子 Agent 暴露、HITL 审批后按原会话恢复 | `gateway/AgentGateway.java` |

**GraphAgent 人事条件路由图**（`hr-graph-agent`，7 节点 · 13 条条件边 · 最大 12 步）：
意图识别与路由 → 统计 / 花名册查询 / 员工档案 / 制度检索（工具节点）→ 汇聚渲染；异动类请求走 员工档案 → 制度检索 → **HarnessAgent 执行节点**（原生工具 + HITL）。

**LoopAgent 答复质量门禁环**（`hr-loop-agent`，最多 3 轮）：
草稿 → 质量门禁 4 维打分（内容完整性 / 数据表格 / 制度出处 / 下一步建议）→ 未通过则带 feedback 定向修订 → 复评。实测首轮缺少行动建议得 67~75 分未通过，第 2 轮修订后 100 分通过（`PASSED_AFTER_REFINE`）。

### 2. 原生 HITL 人工确认全链路

不是前端弹窗模拟，而是完整复用 AgentScope 原生中断与恢复机制：

```
权限规则 ASK → RequireUserConfirmEvent → 挂起并注册待确认项
→ SSE CONFIRM_REQUIRED → 前端审批弹窗（中文工具名 / 说明 / 参数键值）
→ POST /api/chat/confirm → ConfirmResult → 恢复原 Agent 执行 → 工具真正落库 + 审计
```

- 权限引擎只对 `ToolBase` 生效，工具装饰器 `HrSecuredAgentTool extends ToolBase` 精准接管 ASK 规则；
- 支持按「会话 + 工具」一次性批准，兼容 Gateway 的 `gw-*` 会话键；
- 重复 / 过期确认返回 409，前端按钮禁用并给出提示；
- 只读查询不弹窗，仅删除 / 离职 / 调岗 / 改档案 / 薪酬 / 改权限等敏感操作触发审批。

### 3. 完整的记忆与上下文治理

- **双层长期记忆**：`MemoryConfig.FlushTrigger.throttled(...)` + 自定义 flush prompt，`workspace/memory/YYYY-MM-DD.md → MEMORY.md`；
- **上下文压缩**：`CompactionConfig` 30 条消息触发、保留 10 条、压缩前先落盘与卸载；
- **大工具结果卸载**：`ToolResultEvictionConfig` 阈值 80,000 字符、保留预览 2,000 字符；
- **状态持久化**：`JsonFileAgentStateStore`（默认）/ `RedisAgentStateStore` / `MysqlAgentStateStore` 按配置自动选择并降级。

### 4. RAG · MCP · Skill 全部就位

- **RAG**：`SimpleKnowledge` + `TextReader(SplitStrategy.PARAGRAPH)`，向量库 `QdrantStore` / `InMemoryStore`，Embedding 支持 DashScope / OpenAI / 本地 `LocalHashEmbeddingModel`（1024 维），支持 `AGENTIC` 与 `GENERIC` 双模式，新增/删除制度后自动重建索引；
- **MCP**：`McpRegistry` 基于 `McpClientBuilder` 支持 `stdio` / `sse` / `streamableHttp`，通过 `toolkit.registerMcpClient(...)` 动态挂载外部工具；
- **Skill 四层合成**：`MysqlSkillRepository`（`AgentSkillRepository`）+ `workspace/skills/*/SKILL.md` + `enableSkillManageTool(true)` + `SkillToolGroup`；
- **Skill 编排**：`SkillOrchestrationService` 按 `SkillDefinition.SkillStep` 顺序执行，SSE 输出 `SKILL_STEP`。内置 4 个模板：新员工入职全流程、离职交接与权限回收、月度人事合规审计、跨部门调岗协同。

### 5. 多智能体协作与角色化 Gateway

- **Planner(ReActAgent) → Executor(HarnessAgent) → Reviewer(Gateway 合规审计员)** 三阶段协作流，独立入口 `POST /api/collaborate/stream`；
- Gateway 注册 4 个职责隔离的 Agent：`hr-orchestrator`（人事总控）、`hr-roster-clerk`（花名册专员）、`hr-policy-advisor`（制度顾问）、`hr-compliance-auditor`（合规审计员）；
- 3 个 Subagent 声明 + Workspace 人格文件（`AGENTS.md` / `MEMORY.md` / `tools.json` / `skills/` / `subagents/` / `knowledge/` / `plans/`）。

### 6. 工程化与体验细节

- **严格 DDD 分层**：6 个 Maven 模块，依赖单向 `trigger → application → infrastructure → domain → common`，领域层零 Spring 依赖；
- **前后端 SSE 协议**：28 类类型化事件 + 心跳保活 + 有限流终止 + 阻塞调用 `boundedElastic` 卸载；
- **优雅的执行过程展示**：工具调用默认折叠为一行摘要（状态圆点 + 调用次数 + 中文工具名），点击展开查看每条调用的格式化结果，不再让原始 JSON 铺满聊天区；
- **中文 Markdown 渲染**：前端轻量渲染器支持标题、列表、引用、代码块与**表格**（部门人数等统计结果直接以表格呈现）；
- **自研离线模型 `LocalDemoModel`**：无 API Key 时驱动完整 ReAct 循环，支持一次响应多个 `ToolUseBlock`（多意图并行）、跨消息聚合工具结果、双层 JSON 解码与 Markdown 渲染，保证离线也能演示复合问题。

---

## 🏗️ 整体架构

### 系统分层与组件

```mermaid
flowchart TB
    subgraph Client["前端 · 零构建原生 HTML + CSS + JS"]
        UI["智能体对话 · 花名册 · 入转调离 · Skill 编排<br/>RAG 制度库 · 权限与审计 · 架构与状态"]
    end

    subgraph Trigger["hr-trigger 触发层"]
        REST["HrController<br/>REST API"]
        SSE["ChatSseController<br/>SSE 流 / 心跳 / HITL 恢复"]
        RESOLVE["CurrentUserResolver<br/>X-HR-Role / X-HR-Permission-Mode"]
    end

    subgraph App["hr-application 应用层"]
        CHAT["AgentChatService<br/>对话 · 确认 · 中断 · 状态"]
        COLLAB["MultiAgentCollaborationService<br/>Planner → Executor → Reviewer"]
        SKILLAPP["SkillOrchestrationService"]
        EMP["EmployeeApplicationService"]
        RAGAPP["RagApplicationService"]
        GOV["GovernanceApplicationService"]
    end

    subgraph Infra["hr-infrastructure 基础设施层 · AgentScope 装配"]
        FACTORY["AgentFactory<br/>ReActAgent · HarnessAgent"]
        ORC["OrchestrationFactory<br/>GraphAgent · LoopAgent"]
        GW["AgentGateway<br/>GatewayBootstrap + ChatUiChannel"]
        TOOLKIT["HrToolkitFactory / HrTools（22 个 @Tool）<br/>ToolGroup · SkillToolGroup · TodoTools"]
        PERM["HrSecuredAgentTool · ConfirmationService<br/>PermissionContextState（ALLOW/ASK/DENY）"]
        RUNTIME["AgentRuntimeConfig<br/>Memory · Compaction · Eviction · StateStore"]
        RAG["HrKnowledgeBase<br/>SimpleKnowledge + InMemoryStore / QdrantStore"]
        SKILLREPO["MysqlSkillRepository + Workspace SKILL.md"]
        MCP["McpRegistry<br/>stdio / sse / streamableHttp"]
        MAPPER["AgentEventMapper · AuditEventBus<br/>类型化 AgentEvent → SSE"]
        REPO["JDBC 仓储适配器 · RedisCacheService"]
    end

    subgraph Domain["hr-domain 领域层（零 Spring 依赖）"]
        AGG["Employee 聚合根 · EmploymentDomainService<br/>EmploymentEvent 异动快照"]
        PDOM["PermissionDomainService<br/>RBAC 三态策略 · 字段脱敏"]
        SKDOM["SkillDefinition / SkillStep<br/>制度模型 · 仓储端口"]
    end

    subgraph Data["数据与中间件"]
        H2["H2（默认）/ MySQL 8.4"]
        REDIS["Redis 7.4"]
        QDRANT["Qdrant 1.15"]
        FS["Workspace 文件系统<br/>JSON 状态 / 记忆 / Skill / 知识"]
        LLM["Qwen / OpenAI / LocalDemoModel"]
    end

    UI -->|"REST + SSE (text/event-stream)"| Trigger
    REST --> RESOLVE --> App
    SSE --> RESOLVE --> CHAT
    REST --> App
    CHAT --> GW
    CHAT --> FACTORY
    CHAT --> ORC
    CHAT --> SKILLAPP
    COLLAB --> FACTORY
    COLLAB --> GW
    SKILLAPP --> TOOLKIT
    EMP --> AGG
    GOV --> PDOM
    RAGAPP --> RAG
    FACTORY --> TOOLKIT
    FACTORY --> RUNTIME
    ORC --> TOOLKIT
    ORC --> FACTORY
    TOOLKIT --> PERM
    GW --> FACTORY
    PERM --> PDOM
    GW --> MAPPER
    MAPPER --> SSE
    RAG --> QDRANT
    SKILLAPP --> SKILLREPO
    TOOLKIT --> MCP
    REPO --> H2
    REPO --> REDIS
    RUNTIME --> FS
    RUNTIME --> LLM
    AGG --> REPO
```

### 一次对话请求的时序（含原生 HITL）

```mermaid
sequenceDiagram
    autonumber
    participant B as 浏览器 (SSE)
    participant C as ChatSseController
    participant S as AgentChatService
    participant H as ReActAgent / HarnessAgent / GraphAgent / LoopAgent
    participant T as HrTools (@Tool) + HrSecuredAgentTool
    participant P as PermissionDomainService
    participant D as MySQL / H2 / 文件状态

    B->>C: POST /api/chat/stream {mode, message, sessionId, role}
    C->>S: chat(req) → Flux<AgentEvent>
    S->>H: streamEvents(UserMessage, RuntimeContext)
    H->>H: 推理（模型 / LocalDemoModel）→ 产出 ToolUseBlock
    H->>T: 调用工具（RuntimeContext 注入用户身份）
    T->>P: 权限决策 ALLOW / ASK / DENY
    alt DENY
        P-->>T: 拒绝并审计
    else ASK（敏感工具）
        P-->>H: 触发 RequireUserConfirmEvent → 暂停
        H-->>B: SSE CONFIRM_REQUIRED {replyId, toolCalls}
        B->>C: POST /api/chat/confirm {sessionId, replyId, approved}
        C->>S: confirm(...) → 按原模式恢复执行
        S->>H: ChatUiChannel.send(SendOptions, List<Msg>)
    end
    T->>D: 业务落库 + 异动快照 + 审计日志
    H-->>B: TOOL_START / TOOL_RESULT / TEXT_DELTA / AGENT_END / DONE
    B->>B: Markdown 渲染 + 折叠「执行过程」面板
```

### 模块结构（6 个 Maven 模块）

```
hr-agentscope-platform (parent POM)
├── hr-common           共享内核：ApiResponse / BizException / PageResult / HrRole / HrUserContext / SseEventType
├── hr-domain           领域层（零 Spring）：Employee 聚合根、入转调离领域服务、权限三态决策、Skill 与制度模型、仓储端口
├── hr-infrastructure   基础设施：AgentScope 装配（AgentFactory / OrchestrationFactory / Gateway / Toolkit /
│                       Memory / Permission / MCP / Skill / RAG / Event）、JDBC 仓储、Redis、Workspace
├── hr-application      应用层：AgentChatService、MultiAgentCollaborationService、SkillOrchestrationService、
│                       EmployeeApplicationService、RagApplicationService、GovernanceApplicationService
├── hr-trigger          触发层：HrController(REST)、ChatSseController(SSE)、CurrentUserResolver、ApiExceptionHandler
└── hr-app               启动与配置：application.yml、schema.sql / data.sql、workspace 模板、静态资源打包
```

依赖方向严格单向：`hr-trigger → hr-application → hr-infrastructure → hr-domain → hr-common`。

---

## 🧠 AgentScope Java 2.0 能力落地矩阵

| 能力域 | 落地内容 | 关键类 |
|---|---|---|
| **ReAct 内核** | `ReActAgent.builder()` + `RAGMode.AGENTIC` + `stateStore` + `permissionContext` + `AuditMiddleware` + `enableMetaTool` + `enableTaskList` | `AgentFactory.buildReactAgent()` |
| **Harness 工程架构** | Workspace、双层记忆、Compaction、ToolResultEviction、Skill、Subagent、Plan Mode、Gateway | `AgentFactory.buildOrchestrator()` |
| **GraphAgent** | 节点 + 条件边 + 共享状态 + 环路上限，输出 `graph.*` 自定义事件 | `orchestration/GraphAgent.java` |
| **LoopAgent** | 多轮步骤 + Evaluator 终止条件 + 最大迭代，输出 `loop.*` 自定义事件 | `orchestration/LoopAgent.java` |
| **Agent Gateway** | `GatewayBootstrap` + `ChatUiChannel.sendStream`，4 个 Agent 注册、per-session 排队、子 Agent 暴露 | `gateway/AgentGateway.java` |
| **记忆管理** | `MemoryConfig.FlushTrigger.throttled` + `MemoryFlushPrompts`，日记忆 → `MEMORY.md` | `AgentRuntimeConfig.memoryConfig()` |
| **上下文压缩** | `CompactionConfig`：30 条触发 / 保留 10 条 / 压缩前 flush 与 offload | `AgentRuntimeConfig` |
| **大结果卸载** | `ToolResultEvictionConfig`：80,000 字符上限 / 2,000 字符预览 | `AgentRuntimeConfig` |
| **状态持久化** | `JsonFileAgentStateStore` / `RedisAgentStateStore` / `MysqlAgentStateStore` 自动选择 | `AgentRuntimeConfig` |
| **工具调用** | 22 个 `@Tool` 人事工具，`RuntimeContext` 类型化注入 `HrUserContext`，模型不可伪造身份 | `HrTools` |
| **工具分组** | `ToolGroup`（`hr-roster` / `hr-lifecycle` / `hr-extended`）+ `SkillToolGroup` + `TodoTools`，Harness 共 23 个工具 | `HrToolkitFactory` |
| **权限控制** | 三态 ALLOW/ASK/DENY、RBAC 6 角色、字段脱敏、策略解释器、审计日志 | `PermissionDomainService` / `HrSecuredAgentTool` |
| **HITL** | 原生 `RequireUserConfirmEvent` → `CONFIRM_REQUIRED` → `ConfirmResult` 恢复 | `ConfirmationService` / `AgentChatService.confirm` |
| **Middleware** | `AuditMiddleware`：`onAgent` / `onReasoning` 发出 `AGENT_START` 与上下文统计 | `AgentFactory` |
| **RAG** | `SimpleKnowledge` + `TextReader(PARAGRAPH)` + `QdrantStore` / `InMemoryStore` + 多 Provider Embedding | `HrKnowledgeBase` |
| **MCP** | `McpClientBuilder` 支持 stdio / sse / streamableHttp，动态注册工具 | `McpRegistry` |
| **Skill** | `AgentSkillRepository` + `SKILL.md` + 管理工具 + 四层合成 | `MysqlSkillRepository` |
| **Skill 编排** | 按步骤执行并 SSE 输出 `SKILL_STEP` | `SkillOrchestrationService` |
| **多智能体协作** | Planner(ReAct) → Executor(Harness) → Reviewer(合规审计) | `MultiAgentCollaborationService` |
| **Workspace 模板** | `AGENTS.md` / `MEMORY.md` / `tools.json` / `skills/` / `subagents/` / `knowledge/` / `plans/` / `memory/` | `WorkspaceInitializer` |
| **事件与 SSE** | 类型化 `AgentEvent` → `AgentEventMapper` → SSE（事件协议见下） | `AgentEventMapper` / `ChatSseController` |

---

## 🛠️ 技术栈

| 层面 | 技术选型 |
|---|---|
| 语言与运行时 | Java 17 |
| 应用框架 | Spring Boot 3.5.6、Spring WebFlux（Reactor + Netty） |
| Agent 框架 | **AgentScope Java 2.0.5**：`agentscope-core`、`agentscope-harness`、`agentscope-extensions-rag-simple`、`agentscope-extensions-model-dashscope`、`agentscope-extensions-redis`、`agentscope-extensions-mysql` |
| 模型接入 | Qwen（DashScope）/ OpenAI / 内置离线 `LocalDemoModel` |
| RAG 与向量 | AgentScope SimpleKnowledge、`InMemoryStore`、Qdrant 1.15（`io.qdrant:client` 1.17.0）、本地 1024 维哈希 Embedding / DashScope / OpenAI Embedding |
| 关系数据库 | MySQL 8.4（生产） / H2 2.3（默认内存演示），Spring JDBC `JdbcTemplate` |
| 缓存与状态 | Redis 7.4（`Jedis 5.2`、`RedisAgentStateStore`） |
| MCP | `McpClientBuilder`：stdio / sse / streamableHttp |
| 协议与流式 | REST（JSON）+ SSE（`text/event-stream`，类型化事件 + 心跳 + 有限流终止） |
| 架构与设计 | DDD 六模块分层、端口-适配器、领域服务无 Spring 依赖 |
| 前端 | 原生 HTML5 + CSS3 + Vanilla JS（零构建），自定义 Markdown 渲染器，内联 SVG 图标 |
| 基础设施 | Docker Compose（MySQL + Redis + Qdrant）、Maven 多模块 |
| 构建与验证 | Maven、`spring-boot-maven-plugin` repackage、curl / 自动化 SSE 脚本联调 |

---

## 🚀 快速启动

### 环境要求
- JDK 17+
- Maven 3.8+

### 方式一：离线演示（零外部依赖，推荐首次体验）

```bash
# 无需 MySQL / Redis / Qdrant / API Key，模型自动降级为 LocalDemoModel
mvn -q package -DskipTests
java -jar hr-app/target/hr-app-1.0.0.jar
```

访问 **http://127.0.0.1:8090**

首次启动会自动完成：H2 建表与演示数据初始化 → 7 份制度写入 RAG 并切分 8 个分块 → Workspace 模板释放 → HarnessAgent（23 个工具）构建 → AgentGateway 注册 4 个 Agent。

### 方式二：接入真实基础设施

```bash
docker compose up -d   # MySQL 8.4 + Redis 7.4 + Qdrant 1.15

export SPRING_PROFILES_ACTIVE=prod
export DASHSCOPE_API_KEY=sk-xxxx        # 或 OPENAI_API_KEY
export HR_EMBEDDING_PROVIDER=dashscope  # local | dashscope | openai
export HR_MYSQL_ENABLED=true
export HR_REDIS_ENABLED=true
export HR_QDRANT_ENABLED=true

mysql -h127.0.0.1 -P3306 -uhr_agent -p hr_agent < sql/schema.sql
java -jar hr-app/target/hr-app-1.0.0.jar
```

### 核心环境变量

| 变量 | 默认值 | 说明 |
|---|---|---|
| `SERVER_PORT` | `8090` | 服务端口 |
| `AGENTSCOPE_MODEL` | `dashscope:qwen-plus` | 主模型，无 API Key 自动降级 `LocalDemoModel` |
| `AGENTSCOPE_FALLBACK_MODEL` | `dashscope:qwen-max` | 兜底模型 |
| `AGENTSCOPE_MAX_ITERS` | `12` | ReAct 最大迭代轮数 |
| `AGENTSCOPE_WORKSPACE` | `./.agentscope/workspace` | Workspace 路径 |
| `AGENTSCOPE_STATE_DIR` | `./.agentscope/state` | Agent 状态存储目录 |
| `HR_REDIS_ENABLED` | `false` | 启用 Redis 缓存与 `RedisAgentStateStore` |
| `HR_MYSQL_ENABLED` | `false` | 启用 `MysqlAgentStateStore` |
| `HR_QDRANT_ENABLED` | `false` | 启用 Qdrant（否则 `InMemoryStore`） |
| `HR_EMBEDDING_PROVIDER` | `local` | `local` / `dashscope` / `openai` |
| `HR_MCP_SERVERS` | `[]` | `hr.mcp.servers` 配置 stdio / sse / streamableHttp |

---

## 🎬 演示场景

在对话页上方切换「对话模式」与「Agent 角色」后可直接输入：

| 模式 | 示例输入 | 预期效果 |
|---|---|---|
| Gateway / Harness / ReAct | `统计各部门人数 + 实习期手册和注意事项` | 多工具并行（`hr_roster_stats` + `hr_policy_retrieve`），输出部门 Markdown 表格 + 实习制度 6 章 |
| Gateway / Harness / ReAct | `查询 E1008 的档案与年假余额` | `hr_employee_get` + 制度检索，输出档案表与年假条款 |
| **GraphAgent** | `办理 E1017 转正` / `办理 E1019 离职，原因 个人发展` | 异动分支 → HarnessAgent 节点 → 触发原生 HITL → 批准后落库并写异动快照 |
| **GraphAgent** | `统计各部门人数` / `试用期多久？转正需要什么条件？` | 条件边分流到统计 / 制度节点后汇聚渲染 |
| **LoopAgent** | `统计各部门人数` | 首轮缺行动建议被门禁打回 → 第 2 轮定向修订 → 复评 100 分通过 |
| 多智能体协作 | 任意复合任务 | Planner → Executor → Reviewer 三阶段输出 |
| Skill 编排 | 选择「新员工入职全流程」等 4 个 Skill 并执行 | 步骤依次执行，SSE 输出 `SKILL_STEP` × 3 → `DONE` |
| HITL 权限 | 角色切到 `HR_SPECIALIST`，输入 `办理 E1019 离职，原因 个人发展` | 审批弹窗展示中文工具名、说明与参数；批准后员工状态变为 `LEFT`，审计日志落库 |

其它可验证问题：`查询所有员工`、`查询研发中心花名册`、`年假怎么算？`、`离职交接清单有哪些？`、`将 E1011 调岗到产品与设计部 后端架构师`、`办理新员工入职 张小明 到研发中心 高级Java工程师`、`薪酬汇总`、`查询审计日志` 等。

---

## 🔌 接口一览

### REST API（`hr-trigger`）

| 领域 | 接口 |
|---|---|
| 花名册 | `GET /api/employees`、`GET/PUT/DELETE /api/employees/{id}`、`POST /api/employees`、`GET /api/stats` |
| 入转调离 | `POST /api/employees/{id}/regularize`、`POST /api/employees/{id}/transfer`、`POST /api/employees/{id}/offboard`、`GET /api/employees/{id}/history`、`GET /api/events/recent` |
| 拓展场景 | `GET/POST /api/extended/{kind}`（部门编制、招聘、请假、绩效、培训、薪酬等） |
| RAG 制度库 | `GET /api/rag/status`、`POST /api/rag/retrieve`、`GET/POST/DELETE /api/rag/policies` |
| Skill | `GET/POST /api/skills`、`GET /api/skills/executions`、`POST /api/skills/{id}/execute/stream`（SSE） |
| 权限与审计 | `GET/POST/DELETE /api/permissions`、`GET /api/permissions/explain`、`GET /api/audits` |
| 会话与状态 | `GET /api/sessions`、`DELETE /api/sessions/{id}`、`GET /api/agents`、`GET /api/status`、`GET /api/health` |

### SSE 流式接口

| 接口 | 说明 |
|---|---|
| `POST /api/chat/stream` | 统一对话流，`mode` = `gateway` / `harness` / `react` / `graph` / `loop` |
| `POST /api/collaborate/stream` | 多智能体协作流（Planner → Executor → Reviewer） |
| `POST /api/chat/confirm` | HITL 审批恢复（`approved: true/false`） |
| `POST /api/chat/interrupt` | 中断当前会话执行 |
| `GET /api/chat/pending` | 查询待确认操作 |
| `GET /api/events/stream` | 平台实时事件总线（长连接） |

**SSE 事件协议**：
`ROUTE`、`AGENT_START`、`AGENT_END`、`AGENT_RESULT`、`TEXT_DELTA`、`THINKING_DELTA`、`TOOL_START`、`TOOL_DELTA`、`TOOL_RESULT`、`CONFIRM_REQUIRED`、`CONFIRM`、`SUBAGENT_EXPOSED`、`EXTERNAL_EXECUTION`、`SKILL_STEP`、`GRAPH_START`、`GRAPH_NODE`、`GRAPH_EDGE`、`GRAPH_TOOL`、`GRAPH_END`、`LOOP_START`、`LOOP_ITERATION`、`LOOP_STEP`、`LOOP_EVALUATE`、`LOOP_END`、`AUDIT_EVENT`、`ERROR`、`DONE`、`HEARTBEAT`。

### 身份与权限头

请求体或请求头支持：

- `X-HR-Role`：`HR_ADMIN` / `HR_MANAGER` / `HR_SPECIALIST` / `DEPT_MANAGER` / `AUDITOR` / `EMPLOYEE`
- `X-HR-Permission-Mode`：`DEFAULT` / `ACCEPT_EDITS` / `DONT_ASK` / `BYPASS`

> 说明：服务端默认使用 `BYPASS` 仅对敏感工具附加 ASK 规则；真实用户身份由 `RuntimeContext` 注入 `HrUserContext`，模型无法伪造。

---

## 🔐 权限模型与审计

- **RBAC 6 角色**：`HR_ADMIN`、`HR_MANAGER`、`HR_SPECIALIST`、`DEPT_MANAGER`、`AUDITOR`、`EMPLOYEE`；
- **三态决策**：`ALLOW` 直接放行 / `ASK` 触发 HITL 审批 / `DENY` 拒绝并审计；
- **敏感工具**：`hr_employee_delete`、`hr_offboarding`、`hr_salary_summary`、`hr_employee_update`、`hr_policy_delete`、`hr_permission_update` 等；
- **字段脱敏**：薪酬、手机号等字段按角色脱敏返回；
- **审计日志**：`/api/audits` 记录工具名、决策、用户、耗时与成败，前端「权限与审计」页可实时查看；
- **策略解释器**：`/api/permissions/explain` 返回某角色对某工具的决策来源与原因。

---

## 📊 演示数据

- 7 个部门、24 名员工（覆盖在职 / 试用期 / 已离职 / 调岗中 / 待离职 / 休假中等状态）；
- 7 份人事制度（`P001~P007`，涵盖入转调离、考勤假期、合规安全、绩效培训与《实习生手册与实习期注意事项》），RAG 切分为 8 个分块；
- 4 个 Skill 编排：月度人事合规审计、离职交接与权限回收、新员工入职全流程、跨部门调岗协同；
- 4 个 Gateway Agent、3 个 Subagent 声明、7 条权限策略，以及异动流水与审计记录。

---

## ✅ 验证情况

已通过 `mvn -q -o package -DskipTests` 构建与运行时全链路联调：

- 全量 REST 接口返回 200，中文 UTF-8 正常，服务端日志 0 ERROR；
- `gateway` / `harness` / `react` 三种模式完整输出「推理 → 工具调用 → 观察 → 回答」SSE 事件流；
- `graph` 模式：条件边分流（stats / roster / employee / policy / action），异动分支触发 HarnessAgent 节点 HITL，审批后恢复执行；
- `loop` 模式：首轮质量门禁 67~75 分未通过 → 第 2 轮修订 → 100 分通过；
- Skill 编排 3 步顺序执行并输出 `SKILL_STEP` → `DONE`；
- 多智能体协作 Planner → Executor → Reviewer 完整输出并结束；
- 原生 HITL：`CONFIRM_REQUIRED` 暂停 → `/api/chat/confirm` 批准 → 工具实际执行 → 状态变更、异动快照、审计日志落库；重复确认返回 409；
- RAG 制度检索返回带标题 / 版本 / 得分 / 正文的命中结果；
- 前端页面：侧栏仅会话列表滚动、标题区固定；工具调用折叠为「执行过程」面板且状态正确（已完成 / 执行中）；统计结果为 Markdown 表格。

---

## 🗺️ Roadmap

- [ ] 接入真实 MCP Server 示例（文件系统 / 浏览器 / 内部 HR 系统）
- [ ] 增加更多 Skill 编排模板与可视化编排器
- [ ] Agent 评估集与回归测试（RAG 命中率 / 工具调用准确率 / HITL 覆盖率）
- [ ] 多租户与行级数据权限
- [ ] 生产级可观测性（Micrometer + OpenTelemetry Tracing）

---

## 🤝 贡献与反馈

欢迎 Issue / PR。如果这个项目对你有帮助，欢迎点一个 ⭐ Star。

## 📄 License

[MIT](LICENSE) © Gaoxiansheng
