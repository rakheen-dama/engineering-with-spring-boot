package com.engineeringwithspringboot.blobstorage.strategy;

import com.engineeringwithspringboot.blobstorage.FileRecord;
import com.engineeringwithspringboot.blobstorage.FileUploadStrategy;
import com.engineeringwithspringboot.blobstorage.UploadInstruction;
import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import java.util.UUID;
import org.springframework.stereotype.Component;

// Naive: hands the client a presigned URL with no server-side record.
// The server loses track of the upload entirely.
@Component("direct-naive")
public class DirectNaiveUploadStrategy implements FileUploadStrategy {

    private final StorageClient storage;

    public DirectNaiveUploadStrategy(StorageClient storage) {
        this.storage = storage;
    }

    @Override
    public UploadInstruction initiateUpload(String userId, String fileName,
                                            String contentType, long sizeBytes) {
        var fileId = UUID.randomUUID();
        var key = FileRecord.storageKeyFor(fileId, fileName);
        var url = storage.presignedUploadUrl(key, contentType, UPLOAD_URL_TTL);
        return new UploadInstruction.DirectUpload(fileId, url, contentType);
    }
}
