package com.engineeringwithspringboot.showcase.topk.toptitles.snapshots;

import com.fasterxml.jackson.annotation.JsonProperty;

/** The board's windows (contracts/windows.md), in the order in which a title's page has them. */
public enum Window {
    @JsonProperty("last-60-minutes") LAST_60_MINUTES("last-60-minutes"),
    @JsonProperty("today") TODAY("today"),
    @JsonProperty("this-month") THIS_MONTH("this-month"),
    @JsonProperty("ever") EVER("ever");

    private final String key;

    Window(String key) {
        this.key = key;
    }

    /** As the API and the topic say it. */
    public String key() {
        return key;
    }
}
