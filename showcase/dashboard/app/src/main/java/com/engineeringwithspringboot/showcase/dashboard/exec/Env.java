package com.engineeringwithspringboot.showcase.dashboard.exec;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Optional;

/** Where an app runs: its compose project on this machine, or its charts on the k3d cluster. */
public enum Env {
    LOCAL("local"), K3D("k3d");

    private final String key;

    Env(String key) {
        this.key = key;
    }

    @JsonValue
    public String key() {
        return key;
    }

    public static Optional<Env> parse(String value) {
        for (var env : values()) {
            if (env.key.equals(value)) {
                return Optional.of(env);
            }
        }
        return Optional.empty();
    }
}
