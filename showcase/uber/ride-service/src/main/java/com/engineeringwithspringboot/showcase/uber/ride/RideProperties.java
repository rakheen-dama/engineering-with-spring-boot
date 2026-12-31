package com.engineeringwithspringboot.showcase.uber.ride;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code ride.*} part of ride-service.yaml, which says what each is for. */
@ConfigurationProperties("ride")
public record RideProperties(Topics topics, Jobs jobs, Peer location, Peer city) {

    public record Topics(String requests, String updates, String drivers, boolean create, int partitions, short replicas) {
    }

    public record Jobs(Duration relayEvery, Duration overdueEvery, Duration oldFaresEvery) {
    }

    /**
     * Another service.
     *
     * @param token this service's caller token there
     */
    public record Peer(URI url, String token) {

        public Peer {
            if (token == null || token.strip().length() < 16 || token.contains("${")) {      // a variable that isn't set stays as it is written
                throw new IllegalStateException(url + " needs a caller token of at least 16 characters; is its variable set?");
            }
        }

        @Override
        public String toString() {
            return "Peer[" + url + "]";
        }
    }
}
