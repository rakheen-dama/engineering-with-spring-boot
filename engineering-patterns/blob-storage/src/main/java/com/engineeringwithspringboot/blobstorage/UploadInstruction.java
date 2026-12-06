package com.engineeringwithspringboot.blobstorage;

import java.util.List;
import java.util.UUID;

public sealed interface UploadInstruction {

    UUID fileId();

    record ProxyUpload(UUID fileId, String storageKey) implements UploadInstruction {}

    /** The client must PUT with exactly this Content-Type header: it is part of the signature. */
    record DirectUpload(UUID fileId, String presignedUrl, String contentType)
            implements UploadInstruction {}

    record MultipartUpload(UUID fileId, String uploadId, List<PartUrl> partUrls)
            implements UploadInstruction {}

    record PartUrl(int partNumber, String presignedUrl) {}
}
