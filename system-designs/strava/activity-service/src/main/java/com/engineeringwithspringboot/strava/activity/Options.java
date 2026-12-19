package com.engineeringwithspringboot.strava.activity;

import com.engineeringwithspringboot.strava.activity.archive.ArchiveHook;
import com.engineeringwithspringboot.strava.activity.archive.ArchiveStorage;
import com.engineeringwithspringboot.strava.activity.archive.CopyThenSwitchMover;
import com.engineeringwithspringboot.strava.activity.archive.DeleteFirstMover;
import com.engineeringwithspringboot.strava.activity.archive.RouteMover;
import com.engineeringwithspringboot.strava.activity.domain.LiveRouteSource;
import com.engineeringwithspringboot.strava.activity.domain.RouteSource;
import com.engineeringwithspringboot.strava.activity.feed.Feed;
import com.engineeringwithspringboot.strava.activity.feed.KeysetFeed;
import com.engineeringwithspringboot.strava.activity.feed.OffsetFeed;
import com.engineeringwithspringboot.strava.activity.publish.DirectPublisher;
import com.engineeringwithspringboot.strava.activity.publish.Outbox;
import com.engineeringwithspringboot.strava.activity.publish.OutboxPublisher;
import com.engineeringwithspringboot.strava.activity.publish.Publisher;
import com.engineeringwithspringboot.strava.activity.route.PackedRoutes;
import com.engineeringwithspringboot.strava.activity.route.RouteStore;
import com.engineeringwithspringboot.strava.activity.route.RowRoutes;
import com.engineeringwithspringboot.strava.activity.shard.Shards;
import com.engineeringwithspringboot.strava.activity.stats.ActivityStats;
import com.engineeringwithspringboot.strava.activity.stats.EndpointStats;
import com.engineeringwithspringboot.strava.activity.stats.SegmentStats;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** The episodes' options, each chosen by one property (ActivityProperties). */
@Configuration
class Options {

    @Bean
    ActivityStats activityStats(ActivityProperties properties) {
        return switch (properties.stats()) {
            case ENDPOINTS -> new EndpointStats();
            case SEGMENTS -> new SegmentStats();
        };
    }

    @Bean
    Feed feed(ActivityProperties properties, Shards shards) {
        return switch (properties.feed()) {
            case OFFSET -> new OffsetFeed(shards);
            case KEYSET -> new KeysetFeed(shards);
        };
    }

    @Bean
    RouteStore routeStore(ActivityProperties properties) {
        return switch (properties.routes()) {
            case ROWS -> new RowRoutes();
            case PACKED -> new PackedRoutes();
        };
    }

    @Bean
    RouteMover routeMover(ActivityProperties properties, ArchiveStorage storage, ObjectProvider<ArchiveHook> hooks) {
        var seams = hooks.orderedStream().toList();
        return switch (properties.archive()) {
            case DELETE_FIRST -> new DeleteFirstMover(storage, seams);
            case COPY_THEN_SWITCH -> new CopyThenSwitchMover(storage, seams);
        };
    }

    @Bean
    RouteSource routeSource(ActivityProperties properties, RestClient.Builder http) {
        return switch (properties.routeSource()) {
            case LIVE -> new LiveRouteSource(client(http, properties.liveUrl()));
            case DEVICE -> (athlete, activity) -> Optional.empty();
        };
    }

    @Bean
    Publisher publisher(ActivityProperties properties, Outbox outbox, RestClient.Builder http) {
        return switch (properties.publish()) {
            case DIRECT -> new DirectPublisher(client(http, properties.leaderboardUrl()));
            case OUTBOX -> new OutboxPublisher(outbox, properties.topics().activities());
        };
    }

    /** Only the ❌ options of episodes 9 and 10 call another service. Both calls have timeouts; neither is retried. */
    private static RestClient client(RestClient.Builder http, URI url) {
        var requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build());
        requests.setReadTimeout(Duration.ofSeconds(2));
        return http.clone().baseUrl(url.toString()).requestFactory(requests).build();
    }
}
