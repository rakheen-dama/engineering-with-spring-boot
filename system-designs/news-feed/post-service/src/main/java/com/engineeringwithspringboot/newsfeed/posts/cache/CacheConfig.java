package com.engineeringwithspringboot.newsfeed.posts.cache;

import com.engineeringwithspringboot.newsfeed.posts.PostStore;
import com.engineeringwithspringboot.newsfeed.posts.PostsProperties;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

@Configuration
class CacheConfig {

    private List<CacheNode> nodes = List.of();

    @Bean
    @ConditionalOnMissingBean
    CacheHook cacheHook() {
        return postIds -> { };
    }

    @Bean
    PostReads postReads(PostsProperties properties, PostStore store, CacheHook hook, JsonMapper json) {
        if (properties.cache() == PostsProperties.Cache.NONE) {
            return new NoCache(store);
        }
        var redis = properties.redis();
        var expiry = switch (properties.cacheExpiry()) {
            case DAY -> Duration.ofDays(1);
            case STALENESS -> properties.staleness();
        };
        nodes = redis.nodes().stream()
                .map(uri -> new CacheNode(uri, redis.prefix(), redis.timeout(), redis.retryAfter(), expiry, json)).toList();
        var readThrough = new ReadThrough(store, hook);
        return properties.cache() == PostsProperties.Cache.SHARDED ? new ShardedCache(nodes, readThrough)
                : new RedundantCache(nodes, readThrough);
    }

    @PreDestroy
    void close() {
        nodes.forEach(CacheNode::close);
    }
}
