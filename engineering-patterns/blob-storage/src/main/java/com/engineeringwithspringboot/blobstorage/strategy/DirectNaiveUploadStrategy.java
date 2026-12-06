package com.engineeringwithspringboot.blobstorage.strategy;

import com.engineeringwithspringboot.blobstorage.FileRecord;
import com.engineeringwithspringboot.blobstorage.FileRecordRepository;
import com.engineeringwithspringboot.blobstorage.FileUploadStrategy;
import com.engineeringwithspringboot.blobstorage.UploadInstruction;
import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import org.springframework.stereotype.Component;

// What it does: saves a PENDING record, then hands the client a presigned URL. The client
//   uploads straight to storage and is expected to call PUT /files/{id}/complete.
// Why it looks right: the bytes skip the server, and the record lets us track the file.
// What it costs: the client callback is the ONLY way the server learns the upload
//   happened. If the client uploads and then never calls back (tab closed, crash,
//   network drop), the file is in storage but the record stays PENDING.
@Component("direct-naive")
public class DirectNaiveUploadStrategy implements FileUploadStrategy {

    private final FileRecordRepository repository;
    private final StorageClient storage;

    public DirectNaiveUploadStrategy(FileRecordRepository repository, StorageClient storage) {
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
