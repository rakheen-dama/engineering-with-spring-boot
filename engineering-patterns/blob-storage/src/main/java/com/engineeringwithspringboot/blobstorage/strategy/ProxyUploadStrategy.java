package com.engineeringwithspringboot.blobstorage.strategy;

import com.engineeringwithspringboot.blobstorage.FileRecord;
import com.engineeringwithspringboot.blobstorage.FileRecordRepository;
import com.engineeringwithspringboot.blobstorage.FileUploadStrategy;
import com.engineeringwithspringboot.blobstorage.UploadInstruction;
import org.springframework.stereotype.Component;

@Component("proxy")
public class ProxyUploadStrategy implements FileUploadStrategy {

    private final FileRecordRepository repository;

    public ProxyUploadStrategy(FileRecordRepository repository) {
        this.repository = repository;
    }

    @Override
    public UploadInstruction initiateUpload(String userId, String fileName,
                                            String contentType, long sizeBytes) {
        var record = FileRecord.createPending(userId, fileName, contentType, sizeBytes);
        repository.save(record);
        return new UploadInstruction.ProxyUpload(record.getId(), record.getStorageKey());
    }
}
