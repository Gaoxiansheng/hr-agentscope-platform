package com.hr.agent.infrastructure.cache;

import com.hr.agent.infrastructure.agentscope.config.AgentScopeProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import redis.clients.jedis.UnifiedJedis;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Redis 缓存与会话状态加速；Redis 不可用时自动降级到本地内存缓存，保证零外部依赖可启动。
 * AgentScope RedisAgentStateStore 复用同一 UnifiedJedis 连接。
 */
@Service
public class RedisCacheService {

    private static final Logger log = LoggerFactory.getLogger(RedisCacheService.class);
    private final AgentScopeProperties properties;
    private final UnifiedJedis client;
    private final Map<String, CacheEntry> fallback = new ConcurrentHashMap<>();

    private record CacheEntry(String value, long expireAt) {}

    public RedisCacheService(AgentScopeProperties properties) {
        this.properties = properties;
        UnifiedJedis created = null;
        if (properties.redis().enabled()) {
            try {
                String host = properties.redis().host();
                int port = properties.redis().port();
                String secret = properties.redis().secret();
                String authority = (secret == null || secret.isBlank())
                        ? host + ":" + port : ":" + secret + "@" + host + ":" + port;
                created = new UnifiedJedis(URI.create("redis://" + authority));
                created.ping();
                log.info("[Redis] 已连接 {}:{}", host, port);
            } catch (Exception ex) {
                log.warn("[Redis] 连接不可用，降级为本地内存缓存: {}", ex.getMessage());
                if (created != null) created.close();
                created = null;
            }
        }
        this.client = created;
    }

    public boolean isRedisAvailable() {
        return client != null;
    }

    public UnifiedJedis jedisClient() {
        return client;
    }

    public void put(String key, String value, Duration ttl) {
        String full = prefix(key);
        if (client != null) {
            try {
                client.setex(full, Math.max(1, ttl.getSeconds()), value);
                return;
            } catch (Exception ex) {
                log.warn("[Redis] SET 失败，写入本地缓存: {}", ex.getMessage());
            }
        }
        fallback.put(full, new CacheEntry(value, System.currentTimeMillis() + ttl.toMillis()));
    }

    public String get(String key) {
        String full = prefix(key);
        if (client != null) {
            try {
                return client.get(full);
            } catch (Exception ex) {
                log.warn("[Redis] GET 失败，回退本地缓存: {}", ex.getMessage());
            }
        }
        CacheEntry e = fallback.get(full);
        if (e == null) return null;
        if (e.expireAt() < System.currentTimeMillis()) {
            fallback.remove(full);
            return null;
        }
        return e.value();
    }

    public void delete(String key) {
        String full = prefix(key);
        if (client != null) {
            try {
                client.del(full);
            } catch (Exception ignored) {}
        }
        fallback.remove(full);
    }

    private String prefix(String key) {
        return properties.redis().keyPrefix() + key;
    }
}
