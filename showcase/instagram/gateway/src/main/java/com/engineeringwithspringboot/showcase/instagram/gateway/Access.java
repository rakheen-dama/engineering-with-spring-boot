package com.engineeringwithspringboot.showcase.instagram.gateway;

/** Who may use a route, stated where the route is (contracts/README.md). */
enum Access {
    /** Anyone: the docs, and the switcher's list. */
    OPEN,
    /** Somebody. What they may do there, the service decides. */
    PERSON
}
