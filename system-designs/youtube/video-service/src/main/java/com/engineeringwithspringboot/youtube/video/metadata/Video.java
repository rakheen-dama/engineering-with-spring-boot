package com.engineeringwithspringboot.youtube.video.metadata;

import java.time.Instant;
import java.util.UUID;

/**
 * A video's metadata row. {@code media} is what processing published, as JSON (null until READY); its shape is in
 * contracts/openapi/video-service.yaml ({@code Media}).
 */
public record Video(UUID id, String title, Status status, long sizeBytes, String uploadMode, Long partSize,
                    String uploadId, String media, Instant createdAt, Instant updatedAt) {

    /**
     * UPLOADING → COMPLETING (storage is assembling the parts) → PROCESSING → READY | FAILED; an upload nobody
     * finishes → ABANDONED.
     */
    public enum Status { UPLOADING, COMPLETING, PROCESSING, READY, FAILED, ABANDONED }

    /** The object the client uploads to. */
    public String sourceKey() {
        return sourceKey(id);
    }

    public static String sourceKey(UUID id) {
        return "uploads/" + id;
    }
}
