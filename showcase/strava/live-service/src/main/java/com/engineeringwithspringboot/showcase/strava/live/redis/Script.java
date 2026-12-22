package com.engineeringwithspringboot.showcase.strava.live.redis;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;

/** One of the Lua scripts under live-service/. */
public record Script(String text) {

    public static Script named(String name) {
        try {
            return new Script(new ClassPathResource("live-service/" + name + ".lua").getContentAsString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
