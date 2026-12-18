package com.engineeringwithspringboot.showcase.scalingreads.app.pages;

import io.lettuce.core.ClientOptions.DisconnectedBehavior;
import io.lettuce.core.resource.Transports;
import io.netty.channel.socket.SocketChannel;
import io.netty.resolver.dns.DefaultDnsCache;
import io.netty.resolver.dns.DnsAddressResolverGroup;
import io.netty.resolver.dns.DnsNameResolverBuilder;
import org.springframework.boot.data.redis.autoconfigure.ClientResourcesBuilderCustomizer;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;

/**
 * How the Redis client (Lettuce) behaves when something goes wrong: <b>a connection on which anything failed is never used
 * again.</b> Redis answers in the order it was asked and says nothing about the question, so one answer that is lost or
 * late can be taken for the next one's, and from there on everybody gets somebody else's. (It happened: without memory to
 * read an answer into, the client drops what it has read and goes on.) So it doesn't reconnect by itself, which would also
 * send again what the old connection still had, to a Redis that may have restarted empty. The {@code Sweeper} opens a
 * new connection, once a second, and asks for the address again (by default the client keeps one as long as the DNS server
 * allows: Docker's says 10 minutes).
 *
 * <p>Few commands can be on their way at once, since a closed gate sends none: one for each of 512 requests, or the 8
 * marks of a change. The queue has that bound too; one more fails at once.
 */
@Configuration(proxyBeanMethods = false)
class RedisClient {

    private static final int REMEMBER_ADDRESS = 1;   // s
    private static final int MOST_ON_THEIR_WAY = 512 * Copies.COUNT + 100;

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
