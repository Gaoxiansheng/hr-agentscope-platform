package com.hr.agent.infrastructure.agentscope.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/** AgentScope 运行时与工作区配置（hr.workspace / hr.agentscope / hr.sse）。 */
@ConfigurationProperties(prefix = "hr")
public record AgentScopeProperties(
        Workspace workspace,
        AgentScope agentscope,
        Mysql mysql,
        Redis redis,
        Qdrant qdrant,
        Embedding embedding,
        Mcp mcp,
        Sse sse) {

    public record Workspace(String path, String stateDir) {
        public Workspace {
            if (path == null || path.isBlank()) path = "./.agentscope/workspace";
            if (stateDir == null || stateDir.isBlank()) stateDir = "./.agentscope/state";
        }
    }

    public record AgentScope(String primaryModel, String fallbackModel, int maxIters, int maxRetries,
                             Compaction compaction, Memory memory, ToolResultEviction toolResultEviction) {
        public AgentScope {
            if (primaryModel == null) primaryModel = "dashscope:qwen-plus";
            if (fallbackModel == null) fallbackModel = "dashscope:qwen-max";
            if (maxIters <= 0) maxIters = 12;
            if (compaction == null) compaction = new Compaction(30, 10, true, true);
            if (memory == null) memory = new Memory(10, 2);
            if (toolResultEviction == null) toolResultEviction = new ToolResultEviction(80000, 2000);
        }
    }

    public record Compaction(int triggerMessages, int keepMessages, boolean flushBeforeCompact, boolean offloadBeforeCompact) {}
    public record Memory(int flushMinutes, int consolidationMinGapHours) {}
    public record ToolResultEviction(int maxResultChars, int previewChars) {}

    public record Mysql(boolean enabled, String url, String username, String secret) {
        public Mysql {
            if (url == null) url = "";
            if (username == null) username = "";
            if (secret == null) secret = "";
        }
    }

    public record Redis(boolean enabled, String host, int port, String secret, String keyPrefix) {
        public Redis {
            if (host == null) host = "127.0.0.1";
            if (port <= 0) port = 6379;
            if (secret == null) secret = "";
            if (keyPrefix == null) keyPrefix = "hr-agent:";
        }
    }

    public record Qdrant(boolean enabled, String location, String collection, int dimensions, String secret) {
        public Qdrant {
            if (location == null) location = "127.0.0.1:6334";
            if (collection == null) collection = "hr_policy_kb";
            if (dimensions <= 0) dimensions = 1024;
            if (secret == null) secret = "";
        }
    }

    public record Embedding(String provider, String dashscopeModel, int dimensions) {
        public Embedding {
            if (provider == null) provider = "local";
            if (dashscopeModel == null) dashscopeModel = "text-embedding-v3";
            if (dimensions <= 0) dimensions = 1024;
        }
    }

    public record Mcp(List<Server> servers) {
        public Mcp { if (servers == null) servers = List.of(); }
        public record Server(String name, String transport, String url, String command, List<String> args, int timeoutSeconds) {
            public Server {
                if (transport == null) transport = "streamableHttp";
                if (args == null) args = List.of();
                if (timeoutSeconds <= 0) timeoutSeconds = 30;
            }
        }
    }

    public record Sse(int heartbeatSeconds) {
        public Sse { if (heartbeatSeconds <= 0) heartbeatSeconds = 15; }
    }

    public static AgentScopeProperties defaults() {
        return new AgentScopeProperties(
                new Workspace(null, null), new AgentScope(null, null, 0, 0, null, null, null),
                new Mysql(false, null, null, null), new Redis(false, null, 0, null, null),
                new Qdrant(false, null, null, 0, null), new Embedding(null, null, 0),
                new Mcp(List.of()), new Sse(0));
    }
}
