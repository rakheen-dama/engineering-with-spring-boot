package com.engineeringwithspringboot.temporal;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where the Temporal cluster is. Spring Boot has no service connection for Temporal, so the
 * gRPC target comes from here (compose: a fixed port; tests: the container's mapped port).
 *
 * @param store Temporal's own Postgres database. Only read, by the contracts that show where
 *              Temporal keeps a workflow (episodes 1, 4 and 9).
 */
@ConfigurationProperties("ewsb.temporal")
public record TemporalProperties(String target, String namespace, boolean workersEnabled, Store store) {

    public record Store(String url, String username, String password) {
    }
}
