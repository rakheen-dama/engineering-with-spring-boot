package com.engineeringwithspringboot.showcase.uber.matching.events;

import java.util.function.Predicate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** An event that can never be read, so trying again is of no use. Says what is wrong, never what was sent. */
final class Unreadable extends RuntimeException {

    private Unreadable(String reason) {
        super(reason, null, false, false);
    }

    /** @param whole whether nothing is missing and everything is as the schema says */
    static <T> T orThrow(JsonMapper json, String value, Class<T> type, Predicate<T> whole) {
        T event;
        try {
            event = value == null ? null : json.readValue(value, type);
        } catch (JacksonException e) {
            throw new Unreadable("not JSON, or not the fields of a " + type.getSimpleName());
        }
        if (event == null || !whole.test(event)) {
            throw new Unreadable("a field is missing or not as the schema says");
        }
        return event;
    }
}
