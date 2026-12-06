package com.engineeringwithspringboot.blobstorage.web;

import com.engineeringwithspringboot.blobstorage.FileService;
import com.engineeringwithspringboot.blobstorage.storage.StorageEventProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

// The storage server POSTs here when an object is created (a bucket event notification).
// Anyone who can reach this URL can call it, so:
//  - the caller must present the shared token (compared in constant time), else 401;
//  - the body is trusted for the object key only. completeUpload re-reads existence and
//    size from storage and only ever moves a PENDING record, so a forged, duplicate or
//    late event cannot complete a file that is not really there.
// Responses are deliberate: 204 when handled (including keys with no record and event
// types we don't act on), 400 for a body we cannot read. If storage cannot be reached
// while we check, completeUpload throws, the request fails, and the record stays
// PENDING for the reconciliation sweep.
@RestController
public class StorageEventController {

    private static final String OBJECT_CREATED = "s3:ObjectCreated:";

    private final FileService fileService;
    private final JsonMapper json;
    private final byte[] expectedAuthorization;

    public StorageEventController(FileService fileService, JsonMapper json,
                                  StorageEventProperties events) {
        if (events.token() == null || events.token().isBlank()) {
            throw new IllegalStateException("storage.events.token must be set");
        }
        this.fileService = fileService;
        this.json = json;
        this.expectedAuthorization = ("Bearer " + events.token()).getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping("/storage-events")
    public ResponseEntity<Void> onStorageEvent(
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody(required = false) String body) {
        if (!fromStorage(authorization)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        List<String> createdKeys;
        try {
            createdKeys = createdKeys(body);
        } catch (JacksonException | IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
        createdKeys.forEach(fileService::completeUploadForKey);
        return ResponseEntity.noContent().build();
    }

    private boolean fromStorage(String authorization) {
        return authorization != null && MessageDigest.isEqual(
                expectedAuthorization, authorization.getBytes(StandardCharsets.UTF_8));
    }

    // Keys of the ObjectCreated records in the event. S3-style events URL-encode the key.
    private List<String> createdKeys(String body) {
        if (body == null) {
            throw new IllegalArgumentException("empty body");
        }
        var event = json.readValue(body, StorageEvent.class);
        if (event == null || event.records() == null) {
            throw new IllegalArgumentException("no Records");
        }
        var keys = new ArrayList<String>();
        for (var record : event.records()) {
            if (record == null) {
                throw new IllegalArgumentException("null record");
            }
            if (record.eventName() == null || !record.eventName().startsWith(OBJECT_CREATED)) {
                continue; // e.g. s3:ObjectRemoved:*; nothing to settle
            }
            if (record.s3() == null || record.s3().object() == null || record.s3().object().key() == null) {
                throw new IllegalArgumentException("ObjectCreated record without a key");
            }
            keys.add(URLDecoder.decode(record.s3().object().key(), StandardCharsets.UTF_8));
        }
        return keys;
    }

    // The parts of an S3-style event notification this app reads; the rest is ignored.
    record StorageEvent(@JsonProperty("Records") List<EventRecord> records) {}
    record EventRecord(String eventName, S3Entity s3) {}
    record S3Entity(S3Object object) {}
    record S3Object(String key) {}
}
