package com.engineeringwithspringboot.showcase.uber.location;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code location.*} part of location-service.yaml, which says what each is for. */
@ConfigurationProperties("location")
public record LocationProperties(Topics topics, Redis redis) {

    public record Topics(String drivers, boolean create, int partitions, short replicas) {
    }

    /** @param nodes {@code host:port} of each server; the order says which shard it is */
    public record Redis(List<String> nodes, boolean tls, String username, String password, Duration timeout, Duration reconnectEvery) {

        @Override
        public String toString() {
            return "Redis[" + username + " at " + nodes + "]";
        }
    }
}
