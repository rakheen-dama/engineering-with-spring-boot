package com.engineeringwithspringboot.blobstorage;

import java.util.UUID;

public sealed interface UploadResult {

    record Completed(FileRecord metadata) implements UploadResult {}

    record NotYetUploaded(UUID fileId) implements UploadResult {}

    record AlreadyCompleted(FileRecord metadata) implements UploadResult {}

    record Failed(UUID fileId, String reason) implements UploadResult {}
}
