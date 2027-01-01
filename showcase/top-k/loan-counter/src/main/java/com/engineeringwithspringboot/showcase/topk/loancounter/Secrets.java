package com.engineeringwithspringboot.showcase.topk.loancounter;

/** A secret from the environment. Its text appears in no message. */
final class Secrets {

    private Secrets() {
    }

    /** A variable that isn't set stays in the text as it is written: "${DESK_PASS_KEY}" is no key. */
    static void require(String variable, String value) {
        if (value == null || value.strip().length() < 16 || value.contains("${")) {
            throw new IllegalStateException(variable + " needs at least 16 characters; is it set?");
        }
    }
}
