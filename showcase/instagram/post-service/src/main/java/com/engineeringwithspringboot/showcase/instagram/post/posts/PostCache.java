package com.engineeringwithspringboot.showcase.instagram.post.posts;

import com.engineeringwithspringboot.showcase.instagram.post.PostProperties;
import com.engineeringwithspringboot.showcase.instagram.post.support.Fact;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.ClientOptions.DisconnectedBehavior;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.resource.ClientResources;
import io.lettuce.core.resource.DefaultClientResources;
import io.lettuce.core.resource.Transports;
import io.netty.channel.socket.SocketChannel;
import io.netty.resolver.dns.DefaultDnsCache;
import io.netty.resolver.dns.DnsAddressResolverGroup;
import io.netty.resolver.dns.DnsNameResolverBuilder;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Posts that are read a lot, in three copies (contracts/redis.md): each read asks one server, chosen at random, so a viral post is soon on all
 * of them and its reads are spread. What that server hasn't got comes from DynamoDB. Posts never change, so a copy is never wrong.
 */
@Component
class PostCache {

    /** Who answered: {@code node} from 1, or null for "no server was asked or answered"; {@code loaded} came from DynamoDB. */
    record Source(Integer node, int hits, int loaded) {
    }

    record Read(List<PostView> posts, Source cache, List<Fact> facts) {
    }

    static final Duration EXPIRY = Duration.ofSeconds(60);
    private static final String PREFIX = "post:";
    private static final int REMEMBER_ADDRESS = 1;       // s: a server that was started again may be elsewhere

    private final PostTable table;
    private final JsonMapper json;
    private final String mediaBase;
    private final ClientResources resources;
    private final RedisClient client;
    private final List<CacheNode> nodes;

    PostCache(PostTable table, JsonMapper json, PostProperties properties) {
        this.table = table;
        // An older form of the JSON, without a field that is needed now, is a miss.
        this.json = json.rebuild().enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES).build();
        this.mediaBase = properties.mediaBaseUrl() + "/media/";
        this.resources = DefaultClientResources.builder().ioThreadPoolSize(2).computationThreadPoolSize(2)
                .addressResolverGroup(new DnsAddressResolverGroup(new DnsNameResolverBuilder()
                        .datagramChannelType(Transports.datagramChannelClass())
                        .socketChannelType(Transports.socketChannelClass().asSubclass(SocketChannel.class))
                        .resolveCache(new DefaultDnsCache(0, REMEMBER_ADDRESS, REMEMBER_ADDRESS)))).build();
        this.client = RedisClient.create(resources);
        var redis = properties.redis();
        // It doesn't reconnect by itself, which would send again what the old connection still had: CacheNode opens a new one.
        client.setOptions(ClientOptions.builder().autoReconnect(false).disconnectedBehavior(DisconnectedBehavior.REJECT_COMMANDS)
                .socketOptions(SocketOptions.builder().connectTimeout(CacheNode.CONNECTING).build()).build());
        this.nodes = redis.nodes().stream().map(node -> new CacheNode(client, address(node, redis), redis.timeout())).toList();
    }

    private static RedisURI address(String node, PostProperties.Redis redis) {
        int colon = node.lastIndexOf(':');
        return RedisURI.builder().withHost(node.substring(0, colon)).withPort(Integer.parseInt(node.substring(colon + 1))).withSsl(redis.tls())
                .withAuthentication(redis.username(), redis.password().toCharArray()).withTimeout(CacheNode.CONNECTING).build();
    }

    @Scheduled(fixedDelay = 1_000)
    void connect() {
        nodes.forEach(CacheNode::connect);
    }

    /** Those that exist, in the order asked for. At most 100. */
    Read read(Collection<String> ids) {
        var wanted = new LinkedHashSet<>(ids);
        if (wanted.isEmpty()) {
            return new Read(List.of(), new Source(null, 0, 0), List.of());
        }
        int chosen = ThreadLocalRandom.current().nextInt(nodes.size());
        var node = nodes.get(chosen);
        var answer = node.get(wanted.stream().map(PREFIX::concat).toList());
        var found = new HashMap<String, PostView>();
        answer.orElse(List.of()).stream().map(this::view).filter(Objects::nonNull).forEach(post -> found.put(post.id(), post));
        int hits = found.size();

        var missing = wanted.stream().filter(id -> !found.containsKey(id)).toList();
        var loaded = table.byIds(missing).stream().map(post -> PostView.of(post, mediaBase + post.draftId() + "/")).toList();
        if (answer.isPresent() && !loaded.isEmpty()) {
            var copies = new HashMap<String, String>();
            loaded.forEach(post -> copies.put(PREFIX + post.id(), json.writeValueAsString(post)));
            node.put(copies, EXPIRY);
        }
        loaded.forEach(post -> found.put(post.id(), post));
        var source = new Source(answer.isPresent() ? chosen + 1 : null, hits, loaded.size());
        return new Read(wanted.stream().map(found::get).filter(Objects::nonNull).toList(), source, List.of(fact(source)));
    }

    private Fact fact(Source source) {
        return new Fact("cache", source.node() == null ? "No cache: " + posts(source.loaded()) + " from DynamoDB"
                : "Cache server " + source.node() + " of " + nodes.size() + ": " + posts(source.hits()) + " found, " + source.loaded() + " from DynamoDB");
    }

    private static String posts(int n) {
        return n == 1 ? "1 post" : n + " posts";
    }

    private PostView view(String text) {
        try {
            return json.readValue(text, PostView.class);
        } catch (JacksonException e) {
            return null;
        }
    }

    @PreDestroy
    void close() {
        client.shutdown(0, 2, TimeUnit.SECONDS);
        resources.shutdown(0, 2, TimeUnit.SECONDS);
    }
}
