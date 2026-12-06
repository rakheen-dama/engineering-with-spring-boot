package com.engineeringwithspringboot.blobstorage.strategy;

import com.engineeringwithspringboot.blobstorage.FileRecord;
import com.engineeringwithspringboot.blobstorage.FileRecordRepository;
import com.engineeringwithspringboot.blobstorage.FileUploadStrategy;
import com.engineeringwithspringboot.blobstorage.UploadInstruction;
import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import org.springframework.stereotype.Component;

// Creates a tracked DB record, then hands the client a presigned URL.
// The client uploads directly to S3, then calls completeUpload.
@Component("direct")
public class DirectUploadStrategy implements FileUploadStrategy {

    private final FileRecordRepository repository;
    private final StorageClient storage;

    public DirectUploadStrategy(FileRecordRepository repository, StorageClient storage) {
        this.repository = repository;
        this.storage = storage;
    }

    @Override
    public UploadInstruction initiateUpload(String userId, String fileName,
                                            String contentType, long sizeBytes) {
        var record = FileRecord.createPending(userId, fileName, contentType, sizeBytes);
        repository.save(record);
        var url = storage.presignedUploadUrl(record.getStorageKey(), contentType, UPLOAD_URL_TTL);
        return new UploadInstruction.DirectUpload(record.getId(), url, contentType);
    }
}
