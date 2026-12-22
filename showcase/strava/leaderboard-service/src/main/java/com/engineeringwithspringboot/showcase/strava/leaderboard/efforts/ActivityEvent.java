package com.engineeringwithspringboot.showcase.strava.leaderboard.efforts;

import com.engineeringwithspringboot.showcase.strava.leaderboard.web.AthleteId;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** How an activity stands after a change (contracts/events/activity.schema.json), as far as this service reads it. */
@JsonIgnoreProperties(ignoreUnknown = true)
record ActivityEvent(UUID activityId, String athleteId, String country, String type, String state, Instant endedAt,
                     Long distanceMeters, Long version) {

    private static final Instant YEAR_10000 = Instant.parse("+10000-01-01T00:00:00Z");

    /** It can never be read, so trying again is of no use. Says what is wrong, never what was sent. */
    static final class Unreadable extends RuntimeException {
        Unreadable(String reason) {
            super(reason, null, false, false);
        }
    }

    static ActivityEvent read(JsonMapper json, String value) {
        if (value == null) {
            throw new Unreadable("no value");
        }
        ActivityEvent event;
        try {
            event = json.readValue(value, ActivityEvent.class);
        } catch (JacksonException e) {
            throw new Unreadable("not JSON, or not the fields of an activity");
        }
        if (event == null) {
            throw new Unreadable("null");
        }
        check(event.activityId != null, "activityId");
        check(matches(event.athleteId, AthleteId.FORM), "athleteId");
        check(matches(event.country, "[A-Z]{2}"), "country");
        check(matches(event.type, "RUN|RIDE"), "type");
        check(matches(event.state, "COMPLETE|DELETED"), "state");
        check(event.endedAt != null && event.endedAt.isAfter(Instant.EPOCH) && event.endedAt.isBefore(YEAR_10000), "endedAt");
        check(event.distanceMeters != null && event.distanceMeters >= 0, "distanceMeters");
        check(event.version != null && event.version >= 1, "version");
        return event;
    }

    Effort effort() {
        return new Effort(athleteId, activityId, country, type, endedAt, distanceMeters, state.equals("COMPLETE"), version);
    }

    private static boolean matches(String text, String form) {
        return text != null && text.matches(form);
    }

    private static void check(boolean fine, String field) {
        if (!fine) {
            throw new Unreadable(field + " is missing or not as the schema says");
        }
    }
}
