package com.engineeringwithspringboot.showcase.youtube.video.redis;

import io.lettuce.core.ClientOptions.DisconnectedBehavior;
import io.lettuce.core.resource.Transports;
import io.netty.channel.socket.SocketChannel;
import io.netty.resolver.dns.DefaultDnsCache;
import io.netty.resolver.dns.DnsAddressResolverGroup;
import io.netty.resolver.dns.DnsNameResolverBuilder;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.data.redis.autoconfigure.ClientResourcesBuilderCustomizer;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

/**
 * How the Redis client (Lettuce) behaves when something goes wrong: a connection on which anything failed is never used
 * again. It doesn't reconnect by itself, which would send again what the old connection still had, to a Redis that may
 * have restarted empty. {@code clips.Reopener} opens a new one, once a second, and asks for the address again (by default
 * the client keeps one as long as the DNS server allows: Docker's says 10 minutes).
 */
@Configuration(proxyBeanMethods = false)
class RedisClient {

    private static final int REMEMBER_ADDRESS = 1;   // s
    /** Two for each of 100 requests, and the jobs'. One more than this on its way at once fails. */
    private static final int MOST_ON_THEIR_WAY = 1_000;

    @Bean
    LettuceClientOptionsBuilderCustomizer oneFailureEndsAConnection() {
        return options -> options.autoReconnect(false).disconnectedBehavior(DisconnectedBehavior.REJECT_COMMANDS)
                .requestQueueSize(MOST_ON_THEIR_WAY);
    }

    @Bean
    ClientResourcesBuilderCustomizer askForTheAddressAgain() {
        return resources -> resources
                .addressResolverGroup(new DnsAddressResolverGroup(new DnsNameResolverBuilder()
                        .datagramChannelType(Transports.datagramChannelClass())
                        .socketChannelType(Transports.socketChannelClass().asSubclass(SocketChannel.class))
                        .resolveCache(new DefaultDnsCache(0, REMEMBER_ADDRESS, REMEMBER_ADDRESS))));
    }

    /** The gate hears of every lost connection. Set before the first command, so before the first connection. */
    @Bean
    SmartInitializingSingleton tellTheGate(LettuceConnectionFactory connections, RedisGate gate) {
        return () -> connections.getRequiredNativeClient().addListener(gate.listener());
    }
}
