package com.engineeringwithspringboot.showcase.uber.city.kerbline;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;

/**
 * What came back from Kerbline.
 *
 * @param status 0 if nothing came back: then nobody knows whether it was done
 * @param body   a missing node if there was none, or none that is JSON
 */
public record Answer(int status, JsonNode body) {

    static final Answer NONE = new Answer(0, MissingNode.getInstance());

    public boolean ok() {
        return status / 100 == 2;
    }

    /** Whether the same request may still get another answer (contracts/phone.md, "Asking again"). */
    boolean worthAnotherTry() {
        return switch (status) {
            case 0, 408, 429, 502, 503, 504 -> true;
            default -> false;
        };
    }

    public String code() {
        return body.path("code").asString("");
    }

    /** It is Kerbline that refuses, not somebody on the way: that has a code. */
    public boolean refusedForGood() {
        return (status == 400 || status == 401 || status == 403) && !code().isEmpty();
    }

    /** Kerbline knows this person as something else: a rider, not a driver, or the other way round. It stays that way. */
    public boolean refusesThePerson() {
        return (status == 400 || status == 403) && !code().isEmpty();
    }

    @Override
    public String toString() {
        return status == 0 ? "no answer" : (status + " " + code()).strip();
    }
}
