package com.engineeringwithspringboot.showcase.digitalwallet.gateway;

/** Who may use a route, stated where the route is (contracts/README.md, "Who owns what"). */
enum Access {
    /** Anyone: the docs, and the network's events, which are signed. */
    OPEN,
    /** Anyone, as long as the account switcher is on: its list, opening an account, the demo controls. */
    SWITCHER_ON,
    /** A person or a shop. */
    PERSON,
    /** Pennywell's finance operator. */
    OPERATOR
}
