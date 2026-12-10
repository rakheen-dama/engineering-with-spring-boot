package com.engineeringwithspringboot.vectordatabases.qdrant;

import io.qdrant.client.QdrantClient;
import io.qdrant.client.QdrantGrpcClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(QdrantProperties.class)
class QdrantConfig {

    /** Plain gRPC without TLS: a local container. */
    @Bean(destroyMethod = "close")
    QdrantClient qdrant(QdrantProperties properties) {
        return new QdrantClient(QdrantGrpcClient.newBuilder(properties.host(), properties.grpcPort(), false).build());
    }
}
