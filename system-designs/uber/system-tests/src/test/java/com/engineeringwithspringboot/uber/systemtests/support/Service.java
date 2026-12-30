package com.engineeringwithspringboot.uber.systemtests.support;

import com.engineeringwithspringboot.uber.city.CityApplication;
import com.engineeringwithspringboot.uber.gateway.GatewayApplication;
import com.engineeringwithspringboot.uber.location.LocationApplication;
import com.engineeringwithspringboot.uber.matching.MatchingApplication;
import com.engineeringwithspringboot.uber.ride.RideApplication;

/** The design's services and the city, in the order they start. {@code MATCHING_2} is a second matching instance. */
public enum Service {

    CITY(CityApplication.class, CityApplication.CONFIG_NAME),
    LOCATION(LocationApplication.class, LocationApplication.CONFIG_NAME),
    RIDE(RideApplication.class, RideApplication.CONFIG_NAME),
    MATCHING(MatchingApplication.class, MatchingApplication.CONFIG_NAME),
    MATCHING_2(MatchingApplication.class, MatchingApplication.CONFIG_NAME),
    GATEWAY(GatewayApplication.class, GatewayApplication.CONFIG_NAME);

    final Class<?> main;
    final String configName;

    Service(Class<?> main, String configName) {
        this.main = main;
        this.configName = configName;
    }
}
