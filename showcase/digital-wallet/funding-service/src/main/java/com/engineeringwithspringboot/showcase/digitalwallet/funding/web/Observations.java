package com.engineeringwithspringboot.showcase.digitalwallet.funding.web;

import io.micrometer.common.KeyValue;
import io.micrometer.observation.ObservationFilter;
import io.micrometer.observation.ObservationPredicate;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.web.util.UriUtils;

/**
 * Keeps traces to work someone asked for. Without this, every run of a scheduled task and every health probe starts
 * its own empty trace, and in Jaeger they bury the requests. Work a scheduled task does for a movement of money still gets its
 * span: it continues the trace stored with the row ({@code traceparent}).
 */
@Configuration(proxyBeanMethods = false)
class Observations {

    private static final Pattern USER_ID = Pattern.compile("usr_[0-9A-Za-z]{24}");

    /** A user id opens an account, so whoever may read traces shouldn't find one in the address of a call. */
    @Bean
    ObservationFilter noUserIds() {
        return context -> {
            context.getHighCardinalityKeyValues().stream().toList().forEach(each -> {
                var hidden = withoutUserIds(each.getValue());
                if (!hidden.equals(each.getValue())) {
                    context.addHighCardinalityKeyValue(KeyValue.of(each.getKey(), hidden));
                }
            });
            return context;
        };
    }

    /** Looks at the address as it reads when decoded: {@code usr%5F...} is the same id. */
    static String withoutUserIds(String value) {
        var decoded = value;
        if (value.indexOf('%') >= 0) {
            try {
                decoded = UriUtils.decode(value, StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                // not an encoding: look at it as it is
            }
        }
        var id = USER_ID.matcher(decoded);
        return id.find() ? id.replaceAll("usr_...") : value;
    }

    @Bean
    ObservationPredicate quietObservations() {
        return (name, context) -> {
            if (name.equals("tasks.scheduled.execution")) {
                return false;
            }
            if (context instanceof ServerRequestObservationContext server) {
                return !server.getCarrier().getRequestURI().startsWith("/actuator");
            }
            return true;
        };
    }
}
