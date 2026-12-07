package com.engineeringwithspringboot.blobstorage.storage;

import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CompletedMultipartUpload;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.Event;
import software.amazon.awssdk.services.s3.model.FilterRuleName;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.MultipartUpload;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.UploadPartRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

public class StorageClient {

    private final S3Client s3;
    private final S3Presigner presigner;
    private final String bucket;

    public StorageClient(S3Client s3, S3Presigner presigner, String bucket) {
        this.s3 = s3;
        this.presigner = presigner;
        this.bucket = bucket;
    }

    public void ensureBucketExists() {
        try {
            s3.headBucket(b -> b.bucket(bucket));
        } catch (NoSuchBucketException e) {
            s3.createBucket(b -> b.bucket(bucket));
        }
    }

    // Asks storage to POST an s3:ObjectCreated:* event (single PUT, completed multipart
    // upload, copy) to the target for every object created under keyPrefix.
    // This replaces the bucket's whole notification configuration: the app owns the bucket.
    public void notifyOnObjectCreated(String keyPrefix, String targetArn) {
        s3.putBucketNotificationConfiguration(b -> b
                .bucket(bucket)
                .notificationConfiguration(n -> n.queueConfigurations(q -> q
                        .id("object-created")
                        .queueArn(targetArn)
                        .events(Event.S3_OBJECT_CREATED)
                        .filter(f -> f.key(k -> k.filterRules(r -> r
                                .name(FilterRuleName.PREFIX)
                                .value(keyPrefix)))))));
    }

    public void upload(String key, InputStream content, String contentType, long size) {
        s3.putObject(
                PutObjectRequest.builder()
                        .bucket(bucket)
                        .key(key)
                        .contentType(contentType)
                        .contentLength(size)
                        .build(),
                RequestBody.fromInputStream(content, size));
    }

    public byte[] download(String key) {
        return s3.getObjectAsBytes(b -> b.bucket(bucket).key(key)).asByteArray();
    }

    public boolean exists(String key) {
        try {
            s3.headObject(b -> b.bucket(bucket).key(key));
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        }
    }

    public long objectSize(String key) {
        return s3.headObject(b -> b.bucket(bucket).key(key)).contentLength();
    }

    public void delete(String key) {
        s3.deleteObject(b -> b.bucket(bucket).key(key));
    }

    // Content-Type is part of the signature: the client must send exactly this
    // header, so it cannot upload an executable labelled as a PDF.
    // A presigned PUT cannot cap the body size; the server checks size on completion.
    public String presignedUploadUrl(String key, String contentType, Duration ttl) {
        return presigner.presignPutObject(p -> p
                        .signatureDuration(ttl)
                        .putObjectRequest(r -> r.bucket(bucket).key(key).contentType(contentType)))
                .url().toExternalForm();
    }

    public String initiateMultipartUpload(String key, String contentType) {
        return s3.createMultipartUpload(b -> b.bucket(bucket).key(key).contentType(contentType))
                .uploadId();
    }

    public String presignedPartUploadUrl(String key, String uploadId,
                                         int partNumber, Duration ttl) {
        return presigner.presignUploadPart(p -> p
                        .signatureDuration(ttl)
                        .uploadPartRequest(UploadPartRequest.builder()
                                .bucket(bucket)
                                .key(key)
                                .uploadId(uploadId)
                                .partNumber(partNumber)
                                .build()))
                .url().toExternalForm();
    }

    public void completeMultipartUpload(String key, String uploadId,
                                        List<CompletedPart> parts) {
        s3.completeMultipartUpload(b -> b
                .bucket(bucket)
                .key(key)
                .uploadId(uploadId)
                .multipartUpload(CompletedMultipartUpload.builder().parts(parts).build()));
    }

    public List<String> multipartUploadsInProgress(String key) {
        return s3.listMultipartUploads(b -> b.bucket(bucket).prefix(key)).uploads().stream()
                .filter(upload -> upload.key().equals(key))
                .map(MultipartUpload::uploadId)
                .toList();
    }

    // Parts of an unfinished multipart upload are stored (and billed) until aborted.
    /** An object under a prefix, and when it was written. */
    public record ListedObject(String key, Instant lastModified) {
    }

    /** A multipart upload that was started and neither completed nor aborted. */
    public record OpenMultipartUpload(String key, String uploadId, Instant initiated) {
    }

    public List<ListedObject> listObjects(String prefix) {
        return s3.listObjectsV2Paginator(b -> b.bucket(bucket).prefix(prefix)).contents().stream()
                .map(o -> new ListedObject(o.key(), o.lastModified()))
                .toList();
    }

    public List<OpenMultipartUpload> listMultipartUploads(String prefix) {
        return s3.listMultipartUploadsPaginator(b -> b.bucket(bucket).prefix(prefix)).uploads().stream()
                .map(u -> new OpenMultipartUpload(u.key(), u.uploadId(), u.initiated()))
                .toList();
    }

    public void abortMultipartUpload(String key, String uploadId) {
        s3.abortMultipartUpload(b -> b.bucket(bucket).key(key).uploadId(uploadId));
    }

    public void abortMultipartUploads(String key) {
        for (var uploadId : multipartUploadsInProgress(key)) {
            s3.abortMultipartUpload(b -> b.bucket(bucket).key(key).uploadId(uploadId));
        }
    }

    public String presignedDownloadUrl(String key, Duration ttl) {
        return presigner.presignGetObject(p -> p
                        .signatureDuration(ttl)
                        .getObjectRequest(GetObjectRequest.builder().bucket(bucket).key(key).build()))
                .url().toExternalForm();
    }
}
