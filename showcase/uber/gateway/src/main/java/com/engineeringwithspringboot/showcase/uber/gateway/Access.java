package com.engineeringwithspringboot.showcase.uber.gateway;

/** Who may use a route, stated where the route is (contracts/README.md, "Who owns what"). */
enum Access {
    /** Anyone: the docs, and the switcher's list. */
    OPEN,
    /** Somebody. What they may do there, the service decides. */
    PERSON,
    /** The dispatcher and nobody else. */
    DISPATCHER
}
