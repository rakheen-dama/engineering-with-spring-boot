package com.engineeringwithspringboot.blobstorage.strategy;

import com.engineeringwithspringboot.blobstorage.FileRecord;
import com.engineeringwithspringboot.blobstorage.FileRecordRepository;
import com.engineeringwithspringboot.blobstorage.FileUploadStrategy;
import com.engineeringwithspringboot.blobstorage.UploadInstruction;
import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import java.util.ArrayList;
import org.springframework.stereotype.Component;

// Splits a large file into parts, each uploaded via its own presigned URL.
// After all parts are uploaded the client asks the server to assemble them.
@Component("multipart")
public class MultipartUploadStrategy implements FileUploadStrategy {

    static final long PART_SIZE = 5 * 1024 * 1024; // 5 MB minimum for S3

    private final FileRecordRepository repository;
    private final StorageClient storage;

    public MultipartUploadStrategy(FileRecordRepository repository, StorageClient storage) {
        this.repository = repository;
        this.storage = storage;
    }

    @Override
    public UploadInstruction initiateUpload(String userId, String fileName,
                                            String contentType, long sizeBytes) {
        var record = FileRecord.createPending(userId, fileName, contentType, sizeBytes);
        repository.save(record);

        var uploadId = storage.initiateMultipartUpload(record.getStorageKey(), contentType);

        int partCount = (int) Math.max(1, (sizeBytes + PART_SIZE - 1) / PART_SIZE);
        var partUrls = new ArrayList<UploadInstruction.PartUrl>(partCount);
        for (int i = 1; i <= partCount; i++) {
            var url = storage.presignedPartUploadUrl(
                    record.getStorageKey(), uploadId, i, UPLOAD_URL_TTL);
            partUrls.add(new UploadInstruction.PartUrl(i, url));
        }

        return new UploadInstruction.MultipartUpload(record.getId(), uploadId, partUrls);
    }
}
