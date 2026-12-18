package com.engineeringwithspringboot.showcase.scalingreads.app.pages;

import io.lettuce.core.ClientOptions.DisconnectedBehavior;
import io.lettuce.core.resource.Delay;
import io.lettuce.core.resource.Transports;
import io.netty.channel.socket.SocketChannel;
import io.netty.resolver.dns.DefaultDnsCache;
import io.netty.resolver.dns.DnsAddressResolverGroup;
import io.netty.resolver.dns.DnsNameResolverBuilder;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.data.redis.autoconfigure.ClientResourcesBuilderCustomizer;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;

/**
 * How the Redis client (Lettuce) behaves when Redis is gone. A command fails at once instead of waiting out its timeout
 * in a queue, and what was sent to a Redis that then died is never sent again to its successor: it could be an old page.
 * The client looks for Redis again at least every second (by default the pauses grow to 30 s), and asks for
 * its address again each time (by default it keeps one as long as the DNS server allows: Docker's says 10 minutes).
 */
@Configuration(proxyBeanMethods = false)
class RedisClient {

    private static final int REMEMBER_ADDRESS = 1;   // s

    @Bean
    LettuceClientOptionsBuilderCustomizer failAtOnce() {
        return options -> options.disconnectedBehavior(DisconnectedBehavior.REJECT_COMMANDS);
    }

    @Bean
    ClientResourcesBuilderCustomizer reconnectSoon() {
        return resources -> resources
                .reconnectDelay(Delay.exponential(50, 1_000, TimeUnit.MILLISECONDS, 2))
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
