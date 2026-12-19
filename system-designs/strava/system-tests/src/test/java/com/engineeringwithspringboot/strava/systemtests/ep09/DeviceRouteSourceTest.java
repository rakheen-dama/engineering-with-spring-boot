package com.engineeringwithspringboot.strava.systemtests.ep09;

/** The phone's own copy is the record; live points are only for watching. */
class DeviceRouteSourceTest extends LiveDownContract {

    @Override
    String routeSource() {
        return "device";
    }

    @Override
    String uploadRoute() {
        return "true";
    }
}
