package com.engineeringwithspringboot.vectordatabases.qdrant;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Where Qdrant's gRPC API is. Spring Boot has no service connection for Qdrant, so it is plain configuration. */
@ConfigurationProperties("ewsb.qdrant")
public record QdrantProperties(String host, int grpcPort) {
}
