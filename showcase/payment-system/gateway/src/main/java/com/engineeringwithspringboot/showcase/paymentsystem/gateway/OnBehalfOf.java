package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

/**
 * Whose request a route forwards, and so which identity headers the service gets. Each route states it, and it is
 * checked again when the request is forwarded ({@link OutboundHeaders}): a path that slipped past the sign-in rules
 * would fail there instead of reaching a service as nobody.
 */
enum OnBehalfOf {
    /** Open paths: the card fields and the docs. */
    NOBODY,
    /** A merchant's server or its customer's browser, by signature or publishable key. */
    MERCHANT_API,
    /** A merchant's signed-in staff. */
    MERCHANT_STAFF,
    /** Anyone signed in. */
    STAFF,
    /** Copperbell's operator. */
    OPERATOR_STAFF,
    /** The operator, at a stand-in of the outside world, which isn't told who. */
    OUTSIDE_WORLD
}
