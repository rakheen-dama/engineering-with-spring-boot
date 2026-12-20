package com.engineeringwithspringboot.showcase.strava.companions.saving;

import tools.jackson.databind.JsonNode;

/**
 * What came back, and what a phone does with it (contracts/recording.md, "Answers").
 *
 * @param status 0 if nothing came back: then nobody knows whether the server did what it was asked
 * @param body   null if there was none, or none that is JSON
 */
public record Answer(int status, JsonNode body) {

    public enum Then { GO_ON, SEND_FROM_MISSING, AGAIN, STOP }

    static final Answer NONE = new Answer(0, null);

    public Then then() {
        if (status / 100 == 2) {
            return Then.GO_ON;
        }
        if (status == 409 && code().equals("points-missing")) {
            return Then.SEND_FROM_MISSING;
        }
        var passing = status / 100 != 4 || status == 401 || status == 408 || status == 429;
        return passing || code().isEmpty() ? Then.AGAIN : Then.STOP;      // without a code it isn't Fellmark that refuses
    }

    public String code() {
        return text("code");
    }

    /** A field of the answer, or nothing. */
    String text(String field) {
        return body == null ? "" : body.path(field).asString("");
    }

    /** The first position the server doesn't have, or -1. */
    int missingFrom() {
        return body == null ? -1 : body.path("missingFrom").asInt(-1);
    }
}
