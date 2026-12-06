package com.engineeringwithspringboot.blobstorage.web;

import com.engineeringwithspringboot.blobstorage.UploadInstruction;
import java.util.List;
import java.util.UUID;

public record InitiateResponse(
        UUID fileId,
        String presignedUrl,
        String contentType,
        String uploadId,
        List<UploadInstruction.PartUrl> partUrls
) {
    public static InitiateResponse from(UploadInstruction instruction) {
        return switch (instruction) {
            case UploadInstruction.DirectUpload d ->
                    new InitiateResponse(d.fileId(), d.presignedUrl(), d.contentType(), null, null);
            case UploadInstruction.MultipartUpload m ->
                    new InitiateResponse(m.fileId(), null, null, m.uploadId(), m.partUrls());
            case UploadInstruction.ProxyUpload p ->
                    throw new IllegalArgumentException("Use POST /files for proxy uploads");
        };
    }
}
