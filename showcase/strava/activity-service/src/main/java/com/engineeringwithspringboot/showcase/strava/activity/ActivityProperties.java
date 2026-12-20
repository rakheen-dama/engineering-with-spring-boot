package com.engineeringwithspringboot.showcase.strava.activity;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code activity.*} part of activity-service.yaml, which says what each is for. */
@ConfigurationProperties("activity")
public record ActivityProperties(Database database, int hotMonths, Duration abandonAfter, Topics topics, Storage storage) {

    /** @param urls the shards, in order */
    public record Database(List<String> urls, String username, String password, int poolSize) {

        @Override
        public String toString() {
            return "Database[" + urls + " as " + username + "]";
        }
    }

    public record Topics(String activities, String friendships, boolean create, int partitions, short replicas, Duration checkEvery) {
    }

    public record Storage(URI endpoint, String region, String bucket, String accessKey, String secretKey,
                          Duration attemptTimeout, Duration timeout) {

        @Override
        public String toString() {
            return "Storage[" + endpoint + "/" + bucket + " as " + accessKey + "]";
        }
    }
}
