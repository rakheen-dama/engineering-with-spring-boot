package com.engineeringwithspringboot.cdc;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Everything under {@code cdc.*} in application.yaml. */
@ConfigurationProperties("cdc")
public record CdcProperties(Connect connect, Source source, Target target,
                            boolean schedulesEnabled, Duration pollInterval, Duration cacheTtl) {

    /** Kafka Connect's REST API, and the host names Connect (inside Docker) uses for the two Postgres servers. */
    public record Connect(URI url, boolean register, String sourceHost, String targetHost) {
    }

    /** The shop database as Debezium logs in to it. */
    public record Source(String database, String username, String password) {
    }

    /** The second Postgres server (warehouse and shop_v2) as the app reaches it. */
    public record Target(String host, int port, String username, String password) {
    }
}
