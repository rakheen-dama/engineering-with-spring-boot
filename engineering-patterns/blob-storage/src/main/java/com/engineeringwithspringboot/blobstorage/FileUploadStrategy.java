package com.engineeringwithspringboot.blobstorage;

import java.time.Duration;

public interface FileUploadStrategy {

    /** How long a presigned upload URL stays valid. After this, the client cannot add bytes. */
    Duration UPLOAD_URL_TTL = Duration.ofMinutes(15);

    /**
     * How long an upload admitted before its URL expired may keep streaming before it commits.
     * Storage does not cap this for us; it is the assumption the sweep's final cleanup of a
     * FAILED key rests on (reconciliation.cleanup-after must exceed URL lifetime + this).
     */
    Duration MAX_UPLOAD_DURATION = Duration.ofHours(1);

    UploadInstruction initiateUpload(String userId, String fileName,
                                     String contentType, long sizeBytes);
}
