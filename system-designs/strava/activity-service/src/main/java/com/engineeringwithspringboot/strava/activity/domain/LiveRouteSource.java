package com.engineeringwithspringboot.strava.activity.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.web.client.RestClient;

/**
 * Episode 9's ❌ option: the server already has the points that friends were following, so why upload them again?
 * Because live sharing is allowed to lose them.
 */
public class LiveRouteSource implements RouteSource {

    private static final ParameterizedTypeReference<List<GpsPoint>> POINTS = new ParameterizedTypeReference<>() {
    };

    private final RestClient live;

    public LiveRouteSource(RestClient live) {
        this.live = live;
    }

    @Override
    public Optional<List<GpsPoint>> route(String athleteId, UUID activityId) {
        return Optional.ofNullable(live.get().uri("/internal/live/{athlete}/{activity}/points", athleteId, activityId)
                .retrieve().body(POINTS));
    }
}
