package com.engineeringwithspringboot.showcase.topk.desks;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code desks.*} part of desks.yaml, which says what each is for. */
@ConfigurationProperties("desks")
public record DesksProperties(boolean demo, URI dueslipUrl, String passKey, String openingFigures, Duration giveUpAfter,
                              Duration retryFirst, Duration retryMost) {

    public DesksProperties {
        Secrets.require("DESK_PASS_KEY", passKey);
    }

    @Override
    public String toString() {
        return "DesksProperties[" + dueslipUrl + ", demo " + demo + "]";
    }
}
