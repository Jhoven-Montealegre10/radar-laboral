package com.radar;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
class MatchCache {
    private static final Duration TTL = Duration.ofMinutes(4);
    private static final Duration RETRY_DELAY = Duration.ofSeconds(15);
    private static final int MAX_VALUE_BYTES = 512 * 1024;
    private static final TypeReference<List<WorkspaceApi.Match>> MATCHES = new TypeReference<>() {};

    private final StringRedisTemplate redis;
    private final ObjectMapper json = new ObjectMapper();
    private final boolean enabled;
    private final String prefix;
    private volatile java.time.Instant retryAfter = java.time.Instant.MIN;

    MatchCache(StringRedisTemplate redis, @Value("${app.match-cache.enabled:false}") boolean enabled,
               @Value("${app.match-cache.namespace:radar}") String namespace) {
        this.redis = redis;
        this.enabled = enabled;
        this.prefix = namespace + ":matches:v1:";
    }

    boolean available() {
        return enabled && !java.time.Instant.now().isBefore(retryAfter);
    }

    List<WorkspaceApi.Match> get(String revision, Supplier<List<WorkspaceApi.Match>> load) {
        if (!available()) return load.get();
        String key = prefix + revision;
        try {
            String cached = redis.opsForValue().get(key);
            if (cached != null) return json.readValue(cached, MATCHES);
        } catch (DataAccessException unavailable) {
            deferRetry();
            return load.get();
        } catch (JsonProcessingException invalidEntry) {
            // Recalculate and replace an entry that cannot be read.
        }

        var matches = load.get();
        try {
            String value = json.writeValueAsString(matches);
            if (value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= MAX_VALUE_BYTES) {
                redis.opsForValue().set(key, value, TTL);
            }
        } catch (DataAccessException unavailable) {
            deferRetry();
        } catch (JsonProcessingException unsupportedEntry) {
            // The live result is still usable.
        }
        return matches;
    }

    private void deferRetry() {
        retryAfter = java.time.Instant.now().plus(RETRY_DELAY);
    }
}
