package com.engineeringwithspringboot.showcase.strava.gateway;

/** Who may use a route, stated where the route is (contracts/README.md, "Who owns what"). */
enum Access {
    /** Anyone: the docs. */
    OPEN,
    /** Anyone, as long as the demo is on: the switcher's list. */
    DEMO,
    /** Somebody. What they may do there, the service decides. */
    ATHLETE
}
