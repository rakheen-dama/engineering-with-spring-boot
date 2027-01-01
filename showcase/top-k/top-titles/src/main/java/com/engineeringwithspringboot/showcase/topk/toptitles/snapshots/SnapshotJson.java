package com.engineeringwithspringboot.showcase.topk.toptitles.snapshots;

import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Reads what loan-counter wrote. A field we don't know is ignored; one that is missing isn't. */
@Component
public class SnapshotJson {

    private final JsonMapper json;

    SnapshotJson(JsonMapper json) {
        this.json = json.rebuild().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES).build();
    }

    public <T extends Snapshot> T read(String text, Class<T> type) {
        return json.readValue(text, type);
    }
}
