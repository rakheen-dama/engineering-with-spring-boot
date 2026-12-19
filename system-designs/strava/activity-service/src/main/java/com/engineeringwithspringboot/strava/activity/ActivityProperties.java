package com.engineeringwithspringboot.strava.activity;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Every option is one property (compose.yaml passes each through).
 *
 * @param hotMonths      how many whole months before the current one keep their routes in Postgres (episode 7b)
 * @param abandonAfter   an upload without a new chunk for this long is forgotten (UploadSweep)
 * @param liveUrl        live-service, asked for an activity's points by episode 9's ❌ only
 * @param leaderboardUrl leaderboard-service, called after each save by episode 10's ❌ only
 */
@ConfigurationProperties("activity")
public record ActivityProperties(
        Database database, Stats stats, Feed feed, Routes routes, Sharding sharding, Archive archive, int hotMonths,
        RouteSource routeSource, Publish publish, Duration relayInterval, Duration abandonAfter, Topics topics, Storage storage,
        URI liveUrl, URI leaderboardUrl) {

    /** The shard databases, in order; all as activity-service's own user. */
    public record Database(List<String> urls, String username, String password, int poolSize) {
    }

    /** Episode 2: how time and distance are computed. */
    public enum Stats { ENDPOINTS, SEGMENTS }

    /** Episode 3: how the feed is paged. */
    public enum Feed { OFFSET, KEYSET }

    /** Episode 6: how a route is stored. */
    public enum Routes { ROWS, PACKED }

    /** Episode 7: which shard an activity is on. */
    public enum Sharding { DAY, ATHLETE }

    /** Episode 7b: how old routes move to object storage. */
    public enum Archive { DELETE_FIRST, COPY_THEN_SWITCH }

    /** Episode 9: whose copy of the route is saved. */
    public enum RouteSource { LIVE, DEVICE }

    /** Episode 10: how other services hear of a save. */
    public enum Publish { DIRECT, OUTBOX }

    public record Topics(String activities, String friendships, int partitions) {
    }

    public record Storage(URI endpoint, String region, String accessKey, String secretKey, String bucket) {
    }
}
