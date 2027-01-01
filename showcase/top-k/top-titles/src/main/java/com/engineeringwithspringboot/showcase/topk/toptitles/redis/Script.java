package com.engineeringwithspringboot.showcase.topk.toptitles.redis;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;

/** One of the Lua scripts under top-titles/. */
public record Script(String text) {

    public static Script named(String name) {
        try {
            return new Script(new ClassPathResource("top-titles/" + name + ".lua").getContentAsString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
