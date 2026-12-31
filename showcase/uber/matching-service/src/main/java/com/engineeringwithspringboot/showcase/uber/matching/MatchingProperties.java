package com.engineeringwithspringboot.showcase.uber.matching;

import com.engineeringwithspringboot.showcase.uber.matching.search.Rules;
import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code matching.*} part of matching-service.yaml, which says what each is for. */
@ConfigurationProperties("matching")
public record MatchingProperties(Topics topics, Temporal temporal, Rules search, Peer ride, Peer location, Peer city) {

    public record Topics(String requests, String updates, boolean create, int partitions, short replicas) {
    }

    public record Temporal(String address, String namespace, String taskQueue) {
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
