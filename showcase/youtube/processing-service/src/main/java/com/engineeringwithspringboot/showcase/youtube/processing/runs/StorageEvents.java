package com.engineeringwithspringboot.showcase.youtube.processing.runs;

import com.engineeringwithspringboot.showcase.youtube.processing.ProcessingProperties;
import io.swagger.v3.oas.annotations.Hidden;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Storage says here that a file is complete (contracts/storage.md, "Events"). It says so at least once, and goes on saying it
 * until it gets a 2xx: so what can't be read is answered 204 as well, and only a run that can't be started now is not.
 */
@RestController
@Hidden
class StorageEvents {

    private static final Logger log = LoggerFactory.getLogger(StorageEvents.class);
    private static final Pattern UPLOAD =
            Pattern.compile("uploads/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})");

    private final Runs runs;
    private final Repeats repeats;
    private final JsonMapper json;
    private final String bucket;

    StorageEvents(Runs runs, Repeats repeats, JsonMapper json, ProcessingProperties properties) {
        this.runs = runs;
        this.repeats = repeats;
        this.json = json;
        this.bucket = properties.storage().bucket();
    }

    @PostMapping("/storage-events")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void heard(@RequestBody(required = false) byte[] body) {
        var now = Instant.now();
        for (var record : records(body)) {
            var clipId = upload(record);
            if (clipId == null) {
                log.info("storage sent an event that isn't about an upload: ignored");
            } else if (!runs.start(clipId, completedAt(record), now)) {
                repeats.heard(clipId);
                log.info("clip {}: announced again, ignored", clipId);
            }
        }
    }

    private JsonNode records(byte[] body) {
        try {
            var records = json.readTree(body == null ? new byte[0] : body).path("Records");
            if (records.isArray() && !records.isEmpty()) {
                return records;
            }
        } catch (JacksonException e) {
            // not even JSON
        }
        log.info("storage sent something that can't be read: ignored");
        return json.createArrayNode();
    }

    private UUID upload(JsonNode record) {
        var name = record.path("eventName").asString("");
        if (!name.startsWith("s3:ObjectCreated:") && !name.startsWith("ObjectCreated:")
                || !record.path("s3").path("bucket").path("name").asString("").equals(bucket)) {
            return null;
        }
        try {
            var key = UPLOAD.matcher(URLDecoder.decode(record.path("s3").path("object").path("key").asString(""),
                    StandardCharsets.UTF_8));
            return key.matches() ? UUID.fromString(key.group(1)) : null;
        } catch (IllegalArgumentException e) {              // a % that stands for nothing
            return null;
        }
    }

    private static Instant completedAt(JsonNode record) {
        try {
            return Instant.parse(record.path("eventTime").asString(""));
        } catch (DateTimeParseException e) {
            return null;                                    // video-service knows about when
        }
    }
}
