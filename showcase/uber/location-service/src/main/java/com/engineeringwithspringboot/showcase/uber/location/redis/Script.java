package com.engineeringwithspringboot.showcase.uber.location.redis;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;

/** One of the Lua scripts under location-service/. */
public record Script(String text) {

    public static Script named(String name) {
        try {
            return new Script(new ClassPathResource("location-service/" + name + ".lua").getContentAsString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
