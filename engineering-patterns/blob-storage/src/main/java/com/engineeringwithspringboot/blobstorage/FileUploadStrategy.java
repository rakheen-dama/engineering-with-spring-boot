package com.engineeringwithspringboot.blobstorage;

import java.time.Duration;

public interface FileUploadStrategy {

    /** How long a presigned upload URL stays valid. After this, the client cannot add bytes. */
    Duration UPLOAD_URL_TTL = Duration.ofMinutes(15);

    UploadInstruction initiateUpload(String userId, String fileName,
                                     String contentType, long sizeBytes);
}
