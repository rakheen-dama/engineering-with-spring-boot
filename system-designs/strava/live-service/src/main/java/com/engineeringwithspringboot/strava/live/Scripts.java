package com.engineeringwithspringboot.strava.live;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;

/** The Lua scripts under live-service/. */
final class Scripts {

    private Scripts() {
    }

    static String read(String name) {
        try {
            return new ClassPathResource("live-service/" + name).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
