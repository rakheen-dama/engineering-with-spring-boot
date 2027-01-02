package com.engineeringwithspringboot.showcase.instagram.feed;

import java.net.URI;
import java.time.Duration;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code feed.*} part of feed-service.yaml, which says what each is for. */
@ConfigurationProperties("feed")
public record FeedProperties(Set<Role> roles, Peer post, Peer follow, Queues queues) {

    public enum Role { API, WORKER }

    public FeedProperties {
        if (roles == null || roles.isEmpty()) {
            throw new IllegalStateException("FEED_ROLES needs api, worker or both");
        }
    }

    public boolean is(Role role) {
        return roles.contains(role);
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

    /**
     * @param visibility how long a message stays hidden from the other workers while one has it
     * @param handling   how long one message may take; less than {@code visibility}, or a second worker would get it too
     * @param longPoll   how long a worker waits for a message before it asks again; a stop waits for it too
     */
    public record Queues(String fanout, String chunks, String follows, String deadLetters, Duration visibility,
                         Duration handling, Duration longPoll) {
    }
}
