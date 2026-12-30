package com.engineeringwithspringboot.showcase.uber.ride.rides;

import com.engineeringwithspringboot.showcase.uber.ride.support.Fact;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

/** A ride on its own page: with the server's time, for the countdown, and what happened behind the scenes. */
record RidePage(@JsonUnwrapped Ride ride, Instant serverTime, List<Fact> facts) {

    RidePage withFirst(Fact fact) {
        return new RidePage(ride, serverTime, Stream.concat(Stream.of(fact), facts.stream()).toList());
    }
}
