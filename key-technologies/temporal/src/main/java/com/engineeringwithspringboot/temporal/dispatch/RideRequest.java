package com.engineeringwithspringboot.temporal.dispatch;

import java.time.Duration;
import java.util.List;

/** A rider's request: nearby drivers, best first, and how long each one gets to answer. */
public record RideRequest(String rideId, String city, List<String> candidates, Duration offerFor) {
}
