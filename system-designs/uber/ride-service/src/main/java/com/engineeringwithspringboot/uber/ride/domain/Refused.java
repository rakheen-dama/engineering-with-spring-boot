package com.engineeringwithspringboot.uber.ride.domain;

/** The request was understood and can't be granted as things stand now: 409, with the reason. */
public class Refused extends RuntimeException {

    /** {@code DRIVER_BUSY}, {@code RIDE_CLOSED}, {@code OFFER_OVER}, {@code FARE_EXPIRED}, ... */
    private final String reason;

    public Refused(String reason, String message) {
        super(message);
        this.reason = reason;
    }

    public String reason() {
        return reason;
    }
}
