package com.engineeringwithspringboot.showcase.uber.location.events;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.engineeringwithspringboot.showcase.uber.location.web.UserId;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Whether a driver is on a ride: how things stand, not what changed (contracts/events/driver.schema.json). */
@JsonIgnoreProperties(ignoreUnknown = true)
record DriverEvent(String driverId, Boolean busy, Long version) {

    /** It can never be read, so trying again is of no use. Says what is wrong, never what was sent. */
    static final class Unreadable extends RuntimeException {
        Unreadable(String reason) {
            super(reason, null, false, false);
        }
    }

    static DriverEvent read(JsonMapper json, String value) {
        if (value == null) {
            throw new Unreadable("no value");
        }
        DriverEvent event;
        try {
            event = json.readValue(value, DriverEvent.class);
        } catch (JacksonException e) {
            throw new Unreadable("not JSON, or not the fields of a driver");
        }
        if (event == null || event.driverId == null || !event.driverId.matches(UserId.FORM) || event.busy == null || event.version == null
                || event.version < 0) {
            throw new Unreadable("a field is missing or not as the schema says");
        }
        return event;
    }
}
