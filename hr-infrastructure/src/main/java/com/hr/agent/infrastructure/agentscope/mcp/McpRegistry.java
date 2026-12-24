package com.hr.agent.infrastructure.agentscope.mcp;

import com.hr.agent.infrastructure.agentscope.config.AgentScopeProperties;
import com.hr.agent.infrastructure.agentscope.event.AuditEventBus;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.mcp.McpClientBuilder;
import io.agentscope.core.tool.mcp.McpClientWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP 客户端注册中心：支持 stdio / SSE / Streamable HTTP 三种传输，
 * 将外部 MCP Server 的工具以 mcp__{server}__{tool} 命名并入 Toolkit。
 */
@Component
public class McpRegistry {

    private static final Logger log = LoggerFactory.getLogger(McpRegistry.class);
    private final AgentScopeProperties properties;
    private final AuditEventBus eventBus;
    private final List<McpClientWrapper> clients = new ArrayList<>();

    public McpRegistry(AgentScopeProperties properties, AuditEventBus eventBus) {
        this.properties = properties;
        this.eventBus = eventBus;
    }

    public List<String> registerTo(Toolkit toolkit) {
        List<String> registered = new ArrayList<>();
        for (AgentScopeProperties.Mcp.Server cfg : properties.mcp().servers()) {
            if (cfg.name() == null || cfg.name().isBlank()) continue;
            try {
                McpClientBuilder builder = McpClientBuilder.create(cfg.name())
                        .timeout(Duration.ofSeconds(cfg.timeoutSeconds()));
                String transport = cfg.transport() == null ? "" : cfg.transport().toLowerCase();
                switch (transport) {
                    case "stdio" -> {
                        if (cfg.command() == null || cfg.command().isBlank()) {
                            throw new IllegalArgumentException("stdio MCP 缺少 command");
                        }
                        builder.stdioTransport(cfg.command(), cfg.args().toArray(String[]::new));
                    }
                    case "sse" -> builder.sseTransport(cfg.url());
                    default -> builder.streamableHttpTransport(cfg.url());
                }
                McpClientWrapper client = builder.buildAsync().block();
                if (client != null) {
                    toolkit.registerMcpClient(client).block();
                    clients.add(client);
                    registered.add(cfg.name());
                    eventBus.emit("MCP_EVENT", Map.of("server", cfg.name(), "transport", transport, "status", "CONNECTED"));
                    log.info("[MCP] 已注册服务器 {} ({})", cfg.name(), transport);
                }
            } catch (Exception ex) {
                log.warn("[MCP] 服务器 {} 注册失败（忽略并继续）: {}", cfg.name(), ex.getMessage());
                eventBus.emit("MCP_EVENT", Map.of("server", cfg.name(), "status", "FAILED", "error", ex.getMessage()));
            }
        }
        return registered;
    }

    public Map<String, Object> status() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("configured", properties.mcp().servers().size());
        result.put("connected", clients.size());
        result.put("servers", properties.mcp().servers().stream().map(s -> Map.of(
                "name", s.name() == null ? "" : s.name(),
                "transport", s.transport(),
                "url", s.url() == null ? "" : s.url())).toList());
        return result;
    }
}
