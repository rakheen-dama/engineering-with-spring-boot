package com.engineeringwithspringboot.strava.systemtests.ep09;

import org.junit.jupiter.api.Tag;

/** ❌ The saved route is made of the points live-service received, and it was down for five minutes of them. */
@Tag("known-broken")
class LiveRouteSourceTest extends LiveDownContract {

    @Override
    String routeSource() {
        return "live";
    }

    @Override
    String uploadRoute() {
        return "false";
    }
}
