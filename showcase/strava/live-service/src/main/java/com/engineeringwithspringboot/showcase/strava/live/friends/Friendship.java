package com.engineeringwithspringboot.showcase.strava.live.friends;

import com.engineeringwithspringboot.showcase.strava.live.web.AthleteId;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** What one athlete says about another (contracts/events/friendship.schema.json). Of two about the same pair the higher version is newer. */
@JsonIgnoreProperties(ignoreUnknown = true)
record Friendship(String athleteId, String friendId, Boolean accepted, Long version) {

    /** It can never be read, so trying again is of no use. Says what is wrong, never what was sent. */
    static final class Unreadable extends RuntimeException {
        Unreadable(String reason) {
            super(reason, null, false, false);
        }
    }

    static Friendship read(JsonMapper json, String value) {
        if (value == null) {
            throw new Unreadable("no value");
        }
        Friendship event;
        try {
            event = json.readValue(value, Friendship.class);
        } catch (JacksonException e) {
            throw new Unreadable("not JSON, or not the fields of a friendship");
        }
        if (event == null || !isId(event.athleteId) || !isId(event.friendId) || event.accepted == null
                || event.version == null || event.version < 1) {
            throw new Unreadable("a field is missing or not as the schema says");
        }
        return event;
    }

    private static boolean isId(String id) {
        return id != null && id.matches(AthleteId.FORM);
    }
}
