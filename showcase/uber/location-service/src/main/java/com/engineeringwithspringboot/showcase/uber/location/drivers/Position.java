package com.engineeringwithspringboot.showcase.uber.location.drivers;

import java.time.Instant;

/** @param seenAt when the phone last said so, by the service's clock */
record Position(double lat, double lng, Instant seenAt) {
}
