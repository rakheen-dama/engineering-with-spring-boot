package com.engineeringwithspringboot.blobstorage.web;

import com.engineeringwithspringboot.blobstorage.FileRecord;
import java.util.UUID;

public record FileResponse(
        UUID fileId,
        String fileName,
        String contentType,
        long sizeBytes,
        String status
) {
    public static FileResponse from(FileRecord record) {
        return new FileResponse(
                record.getId(),
                record.getFileName(),
                record.getContentType(),
                record.getSizeBytes(),
                record.getStatus().name());
    }
}
