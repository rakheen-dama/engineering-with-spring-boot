package com.engineeringwithspringboot.showcase.uber.ride.support;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;

/**
 * A request that is turned down, with a code that clients act on. Thrown inside a transaction it takes back what was written.
 * An ordinary outcome, so it carries no stack trace.
 */
public class Refused extends RuntimeException {

    /** This service's part of contracts/README.md, "Error codes": status and text are the table's. */
    public enum Code {
        INVALID_REQUEST(HttpStatus.BAD_REQUEST, "Something in the request is not right."),
        PATH_NOT_PLAIN(HttpStatus.BAD_REQUEST, "This address can't be used."),
        PERSON_UNKNOWN(HttpStatus.UNAUTHORIZED, "Nobody has this name here yet."),
        CALLER_UNKNOWN(HttpStatus.UNAUTHORIZED, "Unknown caller."),
        CALLER_NOT_ALLOWED(HttpStatus.FORBIDDEN, "This caller may not do this."),
        RIDERS_ONLY(HttpStatus.FORBIDDEN, "Only riders can do this."),
        DRIVERS_ONLY(HttpStatus.FORBIDDEN, "Only drivers can do this."),
        NOT_FOUND(HttpStatus.NOT_FOUND, "There is nothing here."),
        METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "This can't be done here."),
        FARE_EXPIRED(HttpStatus.CONFLICT, "This price has run out. Ask for a new one."),
        RIDE_ACTIVE(HttpStatus.CONFLICT, "You already have a ride."),
        RIDE_CHANGED(HttpStatus.CONFLICT, "This ride has moved on."),
        OFFER_OVER(HttpStatus.CONFLICT, "Too late: this offer has ended."),
        RIDE_CLOSED(HttpStatus.CONFLICT, "Too late: this ride isn't looking for a driver any more."),
        DRIVER_BUSY(HttpStatus.CONFLICT, "This driver can't take a ride right now."),
        OFFER_OPEN(HttpStatus.CONFLICT, "Somebody else is looking at this ride."),
        TOO_LATE(HttpStatus.CONFLICT, "Not enough time is left to ask anybody."),
        BODY_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "The request is too large."),
        UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Send JSON."),
        HEADERS_TOO_LARGE(HttpStatus.REQUEST_HEADER_FIELDS_TOO_LARGE, "The request's headers are too large."),
        UNEXPECTED(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong on our side."),
        BUSY(HttpStatus.SERVICE_UNAVAILABLE, "Too much at once. Try again shortly."),
        DATABASE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "The database isn't answering. Try again shortly."),
        PRICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "We can't price this right now."),
        CAR_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "We don't know where the car is right now.");

        private final HttpStatus status;
        private final String text;

        Code(HttpStatus status, String text) {
            this.status = status;
            this.text = text;
        }

        public HttpStatus status() {
            return status;
        }

        public String text() {
            return text;
        }

        /** As the API says it, e.g. {@code not-found}. */
        public String key() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }

        /** Seconds, for every 503; else 0. */
        public int retryAfter() {
            return status != HttpStatus.SERVICE_UNAVAILABLE ? 0 : 1;
        }
    }

    private final Code code;
    private final Map<String, Object> properties = new LinkedHashMap<>();

    public Refused(Code code) {
        super(code.text(), null, false, false);
        this.code = code;
    }

    /** One more field of the answer. */
    public Refused with(String name, Object value) {
        properties.put(name, value);
        return this;
    }

    public Map<String, Object> properties() {
        return properties;
    }

    public Code code() {
        return code;
    }
}
