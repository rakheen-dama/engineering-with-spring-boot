package com.engineeringwithspringboot.strava.systemtests.support;

import com.engineeringwithspringboot.strava.activity.ActivityApplication;
import com.engineeringwithspringboot.strava.gateway.GatewayApplication;
import com.engineeringwithspringboot.strava.leaderboard.LeaderboardApplication;
import com.engineeringwithspringboot.strava.live.LiveApplication;
import com.engineeringwithspringboot.strava.phone.PhoneApplication;

/** The design's services and the phones, in the order they start. */
public enum Service {

    LIVE(LiveApplication.class, LiveApplication.CONFIG_NAME),
    LEADERBOARD(LeaderboardApplication.class, LeaderboardApplication.CONFIG_NAME),
    ACTIVITY(ActivityApplication.class, ActivityApplication.CONFIG_NAME),
    GATEWAY(GatewayApplication.class, GatewayApplication.CONFIG_NAME),
    PHONE(PhoneApplication.class, PhoneApplication.CONFIG_NAME);

    final Class<?> main;
    final String configName;

    Service(Class<?> main, String configName) {
        this.main = main;
        this.configName = configName;
    }
}
