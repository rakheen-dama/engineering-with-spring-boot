package com.engineeringwithspringboot.strava.activity.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Episode 9: whose copy of the route is saved. Empty: the one the phone uploads ({@code device}), which is checked to
 * be whole. The ❌ option takes the points live-service happened to receive.
 */
public interface RouteSource {

    Optional<List<GpsPoint>> route(String athleteId, UUID activityId);
}
