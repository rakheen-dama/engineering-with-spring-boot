package com.engineeringwithspringboot.apidesign.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

@TestConfiguration(proxyBeanMethods = false)
public class TestSupport {

    /** The gRPC server's port, known once it has started (tests run it on a random port). */
    public static class GrpcPort implements org.springframework.context.ApplicationListener<
            org.springframework.grpc.server.lifecycle.GrpcServerStartedEvent> {

        private volatile int port;

        @Override
        public void onApplicationEvent(org.springframework.grpc.server.lifecycle.GrpcServerStartedEvent event) {
            port = event.getPort();
        }

        public int port() {
            return port;
        }
    }

    @Bean
    GrpcPort grpcPort() {
        return new GrpcPort();
    }

    /** Episode 4: the booking side reaches the inventory's HTTP endpoint through this, so its bytes are counted. */
    @Bean(destroyMethod = "close")
    ByteProxy httpInventoryProxy(Environment env) {
        return new ByteProxy(() -> Integer.parseInt(env.getRequiredProperty("local.server.port")));
    }

    /** Episode 4: and the inventory's gRPC server through this. */
    @Bean(destroyMethod = "close")
    ByteProxy grpcInventoryProxy(GrpcPort grpc) {
        return new ByteProxy(grpc::port);
    }

    @Bean
    org.springframework.test.context.DynamicPropertyRegistrar inventoryThroughProxies(ByteProxy httpInventoryProxy,
                                                                                      ByteProxy grpcInventoryProxy) {
        return registry -> {
            registry.add("ewsb.inventory.http-base", () -> "http://127.0.0.1:" + httpInventoryProxy.port());
            registry.add("spring.grpc.client.channel.inventory.target", () -> "127.0.0.1:" + grpcInventoryProxy.port());
        };
    }

    @Bean
    Api api(Environment env) {
        return new Api(env);
    }

    @Bean
    Statements statements(org.springframework.jdbc.core.simple.JdbcClient jdbc) {
        return new Statements(jdbc);
    }

    /** Episode 5: replaces the app's do-nothing observer, so a test can hold one reply. */
    @Bean
    @org.springframework.context.annotation.Primary
    StallingObserver stallingObserver() {
        return new StallingObserver();
    }

    @Bean
    BoomController boomController() {
        return new BoomController();
    }

    @Bean
    Tokens tokens(Environment env) {
        return new Tokens(env);
    }
}
