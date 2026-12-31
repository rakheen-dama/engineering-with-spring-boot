package com.engineeringwithspringboot.showcase.uber.location.drivers;

/** A free driver that a search found, and when they were last heard of (ms). */
record Seen(String driverId, double metres, double lat, double lng, long at) {
}
