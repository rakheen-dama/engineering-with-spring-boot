package com.engineeringwithspringboot.showcase.topk.toptitles.snapshots;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Locale;

public enum Kind {
    @JsonProperty("hour") HOUR,
    @JsonProperty("day") DAY,
    @JsonProperty("month") MONTH;

    /** As the API and the topic say it. */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }
}
