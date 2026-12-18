package com.engineeringwithspringboot.showcase.youtube.gateway;

/** Who may use a route, stated where the route is (contracts/README.md, "Who owns what"). */
enum Access {
    /** Anyone: the docs. */
    OPEN,
    /** Anyone, as long as the switcher is on: its list. */
    SWITCHER_ON,
    /** Somebody. What they may do there, a maker or a learner, the service decides. */
    PERSON
}
