package com.engineeringwithspringboot.showcase.uber.location.redis;

import com.engineeringwithspringboot.showcase.uber.location.LocationProperties;
import io.lettuce.core.RedisURI;
import io.lettuce.core.resource.ClientResources;
import io.lettuce.core.resource.Transports;
import io.netty.channel.socket.SocketChannel;
import io.netty.resolver.dns.DefaultDnsCache;
import io.netty.resolver.dns.DnsAddressResolverGroup;
import io.netty.resolver.dns.DnsNameResolverBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** The Redis servers, in the order of the config: a server's place in the list is its shard's number (contracts/redis.md). */
@Component
public class RedisServers implements DisposableBean {

    private static final int REMEMBER_ADDRESS = 1;                        // s; Docker's DNS says 10 minutes

    private final ClientResources resources;
    private final List<Redis> all = new ArrayList<>();

    RedisServers(LocationProperties properties) {
        var settings = properties.redis();
        resources = ClientResources.builder()
                .addressResolverGroup(new DnsAddressResolverGroup(new DnsNameResolverBuilder()
                        .datagramChannelType(Transports.datagramChannelClass())
                        .socketChannelType(Transports.socketChannelClass().asSubclass(SocketChannel.class))
                        .queryTimeoutMillis(settings.timeout().toMillis())
                        .resolveCache(new DefaultDnsCache(0, REMEMBER_ADDRESS, REMEMBER_ADDRESS))))
                .build();
        for (var node : settings.nodes()) {
            all.add(new Redis("Redis " + (all.size() + 1), address(node, settings), resources));
        }
    }

    private static RedisURI address(String node, LocationProperties.Redis settings) {
        var parts = node.strip().split(":");
        if (parts.length != 2) {
            throw new IllegalStateException("location.redis.nodes: host:port,host:port,... is expected");
        }
        return RedisURI.builder().withHost(parts[0]).withPort(Integer.parseInt(parts[1])).withSsl(settings.tls())
                .withAuthentication(settings.username(), settings.password().toCharArray()).withTimeout(settings.timeout()).build();
    }

    public List<Redis> all() {
        return all;
    }

    /** All at the same time: one that doesn't answer keeps nobody from the others. */
    @Scheduled(fixedDelayString = "${location.redis.reconnect-every}")
    void connect() {
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            all.forEach(redis -> threads.submit(redis::connect));
        }
    }

    @Override
    public void destroy() {
        all.forEach(Redis::close);
        resources.shutdown(0, 2, TimeUnit.SECONDS);
    }
}
