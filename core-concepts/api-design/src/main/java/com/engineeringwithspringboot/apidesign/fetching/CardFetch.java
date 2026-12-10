package com.engineeringwithspringboot.apidesign.fetching;

import java.net.URI;

/**
 * Episode 2, the client side: how the phone gets one {@link EventCard}. Beans are named by strategy; the
 * contract counts the requests and bytes on the {@link Wire}.
 */
public interface CardFetch {

    EventCard load(URI api, long eventId, Wire wire);
}
