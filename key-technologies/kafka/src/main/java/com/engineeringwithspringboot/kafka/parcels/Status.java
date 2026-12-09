package com.engineeringwithspringboot.kafka.parcels;

/** A parcel's journey, in order. A scan's {@code seq} is the ordinal + 1. */
public enum Status {
    PICKED_UP, IN_TRANSIT, OUT_FOR_DELIVERY, DELIVERED
}
