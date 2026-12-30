package com.engineeringwithspringboot.uber.ride.handoff;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * ❌ Save the ride, then call matching-service, which keeps it in memory: the source's first design. A call that fails
 * is forgotten, and so is every ride of an instance that dies; their riders look at "finding a driver" for ever.
 */
public class DirectHandoff implements Handoff {

    private static final Logger log = LoggerFactory.getLogger(DirectHandoff.class);

    private final RestClient matching;

    public DirectHandoff(RestClient matching) {
        this.matching = matching;
    }

    @Override
    public void requested(RideRequested ride) {
    }

    @Override
    public void committed(RideRequested ride) {
        try {
            matching.post().uri("/internal/matches").body(ride).retrieve().toBodilessEntity();
        } catch (RestClientException e) {
            log.warn("ride {} was saved, but matching-service did not take it: {}", ride.rideId(), e.toString());
        }
    }
}
