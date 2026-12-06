package com.engineeringwithspringboot.blobstorage.strategy;

import com.engineeringwithspringboot.blobstorage.FileRecord;
import com.engineeringwithspringboot.blobstorage.FileRecordRepository;
import com.engineeringwithspringboot.blobstorage.FileUploadStrategy;
import com.engineeringwithspringboot.blobstorage.UploadInstruction;
import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import com.engineeringwithspringboot.blobstorage.storage.StorageEventProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

// What it does: the same initiate step as direct-naive (PENDING record + presigned URL),
//   but the object goes under evented/, a prefix the bucket is subscribed to.
// Why it works: when the PUT lands, the storage server itself POSTs an s3:ObjectCreated
//   event to /storage-events, and the app settles the record with completeUpload. The
//   client's callback still works; whichever arrives second is a harmless no-op.
// What it costs: a webhook the storage server must be able to reach, guarded by a shared
//   token. Events can still be lost (app down too long, misconfiguration), so the
//   reconciliation sweep stays as the safety net.
@Component("direct-evented")
public class DirectEventedUploadStrategy implements FileUploadStrategy {

    public static final String KEY_PREFIX = "evented/";

    private static final Logger log = LoggerFactory.getLogger(DirectEventedUploadStrategy.class);

    private final FileRecordRepository repository;
    private final StorageClient storage;
    private final StorageEventProperties events;

    public DirectEventedUploadStrategy(FileRecordRepository repository, StorageClient storage,
                                       StorageEventProperties events) {
        this.repository = repository;
        this.storage = storage;
        this.events = events;
    }

    // Subscribes the bucket once the app is up and able to receive events. If storage
    // rejects the subscription, the exception aborts startup: better than running with
    // events silently off.
    @EventListener(ApplicationReadyEvent.class)
    void subscribeToObjectCreatedEvents() {
        if (events.subscribe()) {
            storage.notifyOnObjectCreated(KEY_PREFIX, events.targetArn());
        } else {
            log.warn("storage.events.target-arn is blank: storage will not report direct-evented "
                    + "uploads; they settle only by client callback or reconciliation");
        }
    }

    @Override
    public UploadInstruction initiateUpload(String userId, String fileName,
                                            String contentType, long sizeBytes) {
        var record = FileRecord.createPending(KEY_PREFIX, userId, fileName, contentType, sizeBytes);
        repository.save(record);
        var url = storage.presignedUploadUrl(record.getStorageKey(), contentType, UPLOAD_URL_TTL);
        return new UploadInstruction.DirectUpload(record.getId(), url, contentType);
    }
}
