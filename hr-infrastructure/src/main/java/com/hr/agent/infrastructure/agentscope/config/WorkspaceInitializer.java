package com.hr.agent.infrastructure.agentscope.config;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

/**
 * 启动时把 classpath:workspace 模板（AGENTS.md / MEMORY.md / skills / subagents / tools.json / knowledge）
 * 释放到可写工作区，遵循 AgentScope "workspace 是 agent 人格与能力的 source of truth" 设计。
 * 仅复制缺失文件，运行期由 agent 写入的 memory/ 与 sessions/ 不会被覆盖。
 */
@Component
public class WorkspaceInitializer {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceInitializer.class);
    private final AgentScopeProperties properties;

    public WorkspaceInitializer(AgentScopeProperties properties) {
        this.properties = properties;
    }

    @PostConstruct
    public void init() throws Exception {
        Path root = Paths.get(properties.workspace().path()).toAbsolutePath().normalize();
        Files.createDirectories(root);
        Files.createDirectories(root.resolve("memory"));
        Files.createDirectories(root.resolve("plans"));
        Files.createDirectories(root.resolve("skills"));
        Files.createDirectories(root.resolve("subagents"));
        Files.createDirectories(root.resolve("knowledge"));
        Path stateDir = Paths.get(properties.workspace().stateDir());
        Files.createDirectories(stateDir);

        var resolver = new PathMatchingResourcePatternResolver();
        Resource[] resources = resolver.getResources("classpath*:workspace/**/*");
        int copied = 0;
        for (Resource res : resources) {
            String rel = res.getURL().toString();
            int idx = rel.indexOf("/workspace/");
            if (idx < 0) continue;
            String path = rel.substring(idx + "/workspace/".length());
            if (path.isBlank() || path.endsWith("/")) continue;
            Path target = root.resolve(path).normalize();
            if (!target.startsWith(root)) continue;
            if (Files.exists(target) && Files.size(target) > 0) continue;
            Files.createDirectories(target.getParent());
            try (InputStream in = res.getInputStream()) {
                Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
                copied++;
            }
        }
        log.info("[Workspace] 就绪: {}（初始化 {} 个模板文件）", root, copied);
    }
}
