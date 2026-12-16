package com.engineeringwithspringboot.youtube.processing.events;

import com.engineeringwithspringboot.youtube.processing.ProcessingProperties;
import com.engineeringwithspringboot.youtube.processing.workflow.Starter;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * Storage POSTs here when an object is created under uploads/ (an S3-style event notification). Answers 204 once
 * every upload in the event has a workflow (started now or earlier); anything else (Temporal unreachable) fails the
 * request, and storage delivers the event again later. 401 without the shared token.
 */
@RestController
class StorageEventController {

    private static final Pattern UPLOAD = Pattern.compile("uploads/([0-9a-f-]{36})");

    private final Starter starter;
    private final byte[] expected;
    private final String bucket;

    StorageEventController(Starter starter, ProcessingProperties properties) {
        this.starter = starter;
        this.expected = ("Bearer " + properties.storage().eventsToken()).getBytes(StandardCharsets.UTF_8);
        this.bucket = properties.storage().bucket();
    }

    @PostMapping("/storage-events")
    ResponseEntity<Void> onEvent(@RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                 @RequestBody JsonNode event) {
        if (auth == null || !MessageDigest.isEqual(expected, auth.getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(401).build();
        }
        for (var record : event.path("Records")) {
            if (!record.path("eventName").asString("").startsWith("s3:ObjectCreated:")
                    || !record.path("s3").path("bucket").path("name").asString("").equals(bucket)) {
                continue;
            }
            var key = URLDecoder.decode(record.path("s3").path("object").path("key").asString(""),
                    StandardCharsets.UTF_8);
            var upload = UPLOAD.matcher(key);
            if (upload.matches()) {
                starter.uploaded(upload.group(1), key);
            }
        }
        return ResponseEntity.noContent().build();
    }
}
