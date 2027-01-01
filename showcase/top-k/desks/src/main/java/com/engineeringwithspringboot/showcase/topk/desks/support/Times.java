package com.engineeringwithspringboot.showcase.topk.desks.support;

import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.JacksonModule;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.module.SimpleModule;

/** The clock, and times as every contract writes them: UTC, always three digits of milliseconds, cut and never rounded. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class Times {

    private static final DateTimeFormatter FORM = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    public static String text(Instant time) {
        return FORM.format(time);
    }

    @Bean
    InstantSource clock() {
        return InstantSource.system();
    }

    @Bean
    JacksonModule threeDigits() {
        return new SimpleModule().addSerializer(Instant.class, new ValueSerializer<>() {
            @Override
            public void serialize(Instant time, JsonGenerator json, SerializationContext context) {
                json.writeString(text(time));
            }
        });
    }
}
