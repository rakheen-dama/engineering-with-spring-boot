package com.engineeringwithspringboot.showcase.instagram.post;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/** The {@code post.*} part of post-service.yaml, which says what each is for. */
@ConfigurationProperties("post")
public record PostProperties(String fanoutQueue, Redis redis, Storage storage, URI uploadBaseUrl, URI mediaBaseUrl, Limits limits) {

    /** @param nodes {@code host:port} of each copy */
    public record Redis(List<String> nodes, boolean tls, String username, String password, Duration timeout) {

        @Override
        public String toString() {
            return "Redis[" + username + " at " + nodes + "]";
        }
    }

    public record Storage(URI endpoint, String region, String bucket, String accessKey, String secretKey) {

        @Override
        public String toString() {
            return "Storage[" + endpoint + "/" + bucket + " as " + accessKey + "]";
        }
    }

    public record Limits(DataSize photo, DataSize video, Duration videoLength) {
    }
}
