package com.engineeringwithspringboot.redis;

import io.lettuce.core.resource.ClientResources;
import io.lettuce.core.resource.DefaultClientResources;
import io.lettuce.core.resource.MappingSocketAddressResolver;
import io.lettuce.core.internal.HostAndPort;
import java.util.List;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/** Same image tag as compose.yaml. */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    public static final DockerImageName REDIS = DockerImageName.parse("redis:8.12.1-alpine");
    static final List<Integer> CLUSTER_PORTS = List.of(7101, 7102, 7103);

    @Bean
    GenericContainer<?> redisPrimary() {
        return new GenericContainer<>(REDIS).withExposedPorts(6379);
    }

    /** cluster/start-cluster.sh, the same script compose.yaml runs. */
    @Bean
    GenericContainer<?> redisCluster() {
        return new GenericContainer<>(REDIS)
                .withCopyFileToContainer(MountableFile.forHostPath("cluster/start-cluster.sh"), "/start-cluster.sh")
                .withCreateContainerCmdModifier(cmd -> cmd.withEntrypoint("/bin/sh", "/start-cluster.sh"))
                .withExposedPorts(CLUSTER_PORTS.toArray(Integer[]::new))
                .waitingFor(Wait.forLogMessage(".*cluster ready.*", 1));
    }

    @Bean
    DynamicPropertyRegistrar redisEndpoints(GenericContainer<?> redisPrimary, GenericContainer<?> redisCluster) {
        return registry -> {
            registry.add("ewsb.redis.primary",
                    () -> "redis://%s:%d".formatted(redisPrimary.getHost(), redisPrimary.getMappedPort(6379)));
            for (int i = 0; i < CLUSTER_PORTS.size(); i++) {
                int port = CLUSTER_PORTS.get(i);
                registry.add("ewsb.redis.cluster[" + i + "]",
                        () -> "redis://%s:%d".formatted(redisCluster.getHost(), redisCluster.getMappedPort(port)));
            }
        };
    }

    /**
     * Docker NAT, tests only. The cluster nodes announce {@code 127.0.0.1:7101..7103} (in CLUSTER SHARDS and
     * in MOVED replies), but Testcontainers publishes them on random host ports. This maps each announced
     * address to the published one. compose.yaml publishes the ports 1:1, so bootRun needs none of this.
     */
    @Bean(destroyMethod = "shutdown")
    @Primary
    ClientResources clusterNatClientResources(GenericContainer<?> redisCluster) {
        return DefaultClientResources.builder()
                .socketAddressResolver(MappingSocketAddressResolver.create((HostAndPort announced) ->
                        CLUSTER_PORTS.contains(announced.getPort()) && announced.getHostText().equals("127.0.0.1")
                                ? HostAndPort.of(redisCluster.getHost(), redisCluster.getMappedPort(announced.getPort()))
                                : announced))
                .build();
    }
}
