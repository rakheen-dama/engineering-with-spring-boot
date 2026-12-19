package com.engineeringwithspringboot.strava.systemtests.ep06;

/** One value per route, holding the small differences between neighbouring points. */
class PackedRoutesTest extends RouteStorageContract {

    @Override
    String routes() {
        return "packed";
    }
}
