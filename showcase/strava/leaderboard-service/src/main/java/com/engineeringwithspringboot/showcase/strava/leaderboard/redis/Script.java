package com.engineeringwithspringboot.showcase.strava.leaderboard.redis;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;

/** One of the Lua scripts under leaderboard-service/. */
public record Script(String text) {

    public static Script named(String name) {
        try {
            return new Script(new ClassPathResource("leaderboard-service/" + name + ".lua").getContentAsString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
