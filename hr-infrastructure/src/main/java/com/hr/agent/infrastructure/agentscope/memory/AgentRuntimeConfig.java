package com.hr.agent.infrastructure.agentscope.memory;

import com.hr.agent.infrastructure.agentscope.config.AgentScopeProperties;
import com.hr.agent.infrastructure.cache.RedisCacheService;
import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionMode;
import io.agentscope.core.permission.PermissionRule;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.state.JsonFileAgentStateStore;
import io.agentscope.extensions.mysql.state.MysqlAgentStateStore;
import io.agentscope.extensions.redis.state.RedisAgentStateStore;
import io.agentscope.harness.agent.memory.MemoryConfig;
import io.agentscope.harness.agent.memory.compaction.CompactionConfig;
import io.agentscope.harness.agent.memory.compaction.ToolResultEvictionConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.Set;

/**
 * AgentScope 2.0 上下文与记忆工厂：
 * - 双层长期记忆（memory/YYYY-MM-DD.md → MEMORY.md）+ Flush 节流
 * - 对话压缩 CompactionConfig + 大工具结果卸载 ToolResultEvictionConfig
 * - 分布式状态存储 RedisAgentStateStore / MysqlAgentStateStore / JsonFileAgentStateStore
 * - 三态权限规则 PermissionContextState（ALLOW / ASK / DENY）
 */
@Component
public class AgentRuntimeConfig {

    private static final Logger log = LoggerFactory.getLogger(AgentRuntimeConfig.class);
    private static final Set<String> ASK_TOOLS = Set.of(
            "hr_employee_delete", "hr_offboarding", "hr_employee_update",
            "hr_salary_summary", "hr_policy_delete", "hr_permission_update");

    private final AgentScopeProperties properties;
    private final RedisCacheService redisCache;
    private final DataSource dataSource;
    private final AgentStateStore stateStore;
    private final CompactionConfig compactionConfig;
    private final MemoryConfig memoryConfig;
    private final ToolResultEvictionConfig evictionConfig;

    public AgentRuntimeConfig(AgentScopeProperties properties, RedisCacheService redisCache, DataSource dataSource) {
        this.properties = properties;
        this.redisCache = redisCache;
        this.dataSource = dataSource;
        this.stateStore = resolveStateStore();
        var c = properties.agentscope().compaction();
        var m = properties.agentscope().memory();
        var e = properties.agentscope().toolResultEviction();
        this.compactionConfig = CompactionConfig.builder()
                .triggerMessages(c.triggerMessages())
                .keepMessages(c.keepMessages())
                .flushBeforeCompact(c.flushBeforeCompact())
                .offloadBeforeCompact(c.offloadBeforeCompact())
                .build();
        this.memoryConfig = MemoryConfig.builder()
                .flushTrigger(MemoryConfig.FlushTrigger.throttled(Duration.ofMinutes(m.flushMinutes())))
                .consolidationMinGap(Duration.ofHours(m.consolidationMinGapHours()))
                .flushPrompt(MemoryFlushPrompts.HR_FLUSH_PROMPT)
                .build();
        this.evictionConfig = ToolResultEvictionConfig.builder()
                .maxResultChars(e.maxResultChars())
                .previewChars(e.previewChars())
                .build();
        log.info("[Memory] stateStore={}, compaction={}msgs/keep={}, flush={}min, eviction={}chars",
                stateStore.getClass().getSimpleName(), c.triggerMessages(), c.keepMessages(),
                m.flushMinutes(), e.maxResultChars());
    }

    public AgentStateStore stateStore() { return stateStore; }
    public CompactionConfig compactionConfig() { return compactionConfig; }
    public MemoryConfig memoryConfig() { return memoryConfig; }
    public ToolResultEvictionConfig evictionConfig() { return evictionConfig; }
    public String stateStoreName() { return stateStore.getClass().getSimpleName(); }
    public boolean redisBacked() { return stateStore instanceof RedisAgentStateStore; }
    public boolean mysqlBacked() { return stateStore instanceof MysqlAgentStateStore; }

    private AgentStateStore resolveStateStore() {
        if (properties.redis().enabled() && redisCache.isRedisAvailable()) {
            try {
                return RedisAgentStateStore.builder()
                        .jedisClient(redisCache.jedisClient())
                        .keyPrefix(properties.redis().keyPrefix())
                        .build();
            } catch (Exception ex) {
                log.warn("[StateStore] RedisAgentStateStore 初始化失败，降级本地文件: {}", ex.getMessage());
            }
        }
        if (properties.mysql().enabled()) {
            try {
                return new MysqlAgentStateStore(dataSource);
            } catch (Exception ex) {
                log.warn("[StateStore] MysqlAgentStateStore 初始化失败，降级本地文件: {}", ex.getMessage());
            }
        }
        Path dir = Paths.get(properties.workspace().stateDir());
        return new JsonFileAgentStateStore(dir);
    }

    /** 构建符合 AgentScope 三态权限模型的 PermissionContextState。 */
    public PermissionContextState permissionContext(String mode) {
        PermissionMode pm = PermissionMode.fromString(mode == null ? "DEFAULT" : mode);
        var builder = PermissionContextState.builder().mode(pm);
        for (String tool : ASK_TOOLS) {
            // ruleContent 为空表示匹配该工具的全部调用，从而触发 AgentScope 原生 CONFIRM_REQUIRED 流程
            builder.addAskRule(tool, new PermissionRule(tool, "", PermissionBehavior.ASK, "hr-policy"));
        }
        return builder.build();
    }

    /** 记忆 Flush 专用提示词：显式禁止把完整身份证号/薪资写入长期记忆。 */
    public static final class MemoryFlushPrompts {
        public static final String HR_FLUSH_PROMPT = """
                You are the HR Agent memory distiller. Extract durable, non-sensitive facts from the conversation
                into the daily memory ledger (Chinese preferred).
                Rules:
                - Record only stable preferences, recurring workflows, and business conventions.
                - NEVER record full ID card numbers, phone numbers, bank accounts, or exact salary figures.
                - Do not record transient tool results or full employee rosters (query the database instead).
                - Keep each fact short and dated.
                """;
        private MemoryFlushPrompts() {}
    }
}
