package com.engineeringwithspringboot.youtube.processing.storage;

import com.engineeringwithspringboot.youtube.processing.ProcessingProperties;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.BucketAlreadyOwnedByYouException;
import software.amazon.awssdk.services.s3.model.Event;
import software.amazon.awssdk.services.s3.model.FilterRule;
import software.amazon.awssdk.services.s3.model.FilterRuleName;
import software.amazon.awssdk.services.s3.model.MetadataDirective;
import software.amazon.awssdk.services.s3.model.NotificationConfiguration;
import software.amazon.awssdk.services.s3.model.NotificationConfigurationFilter;
import software.amazon.awssdk.services.s3.model.QueueConfiguration;
import software.amazon.awssdk.services.s3.model.S3KeyFilter;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;

/**
 * The videos bucket, as processing uses it: reads {@code uploads/}, writes {@code work/} (the pipeline's intermediate
 * files, passed between activities by key) and {@code media/} (what viewers stream). Only {@code uploads/} raises
 * events: if processing's own writes did, each would start processing again (AWS warns about exactly that loop).
 */
@Component
public class Bucket implements AutoCloseable {

    /** Published segments never change: a cache (the edge, a browser) may keep them for a year. */
    public static final String IMMUTABLE = "public, max-age=31536000, immutable";
    /** Playlists could be republished: short. */
    public static final String SHORT = "public, max-age=60";

    private final S3Client s3;
    private final String bucket;

    public Bucket(ProcessingProperties properties) {
        var storage = properties.storage();
        this.bucket = storage.bucket();
        this.s3 = S3Client.builder()
                .endpointOverride(storage.endpoint())
                .region(Region.of(storage.region()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(storage.accessKey(), storage.secretKey())))
                .forcePathStyle(true)
                // Generous: a source can be gigabytes. Activities heartbeat meanwhile, so a dead worker is still
                // noticed within the heartbeat timeout.
                .overrideConfiguration(o -> o.apiCallAttemptTimeout(Duration.ofMinutes(5))
                        .apiCallTimeout(Duration.ofMinutes(15)))
                .build();
        ensureExists();
        if (storage.eventsTargetArn() != null && !storage.eventsTargetArn().isBlank()) {
            notifyOnUploads(storage.eventsTargetArn());
        }
    }

    public String name() {
        return bucket;
    }

    private void ensureExists() {
        try {
            s3.headBucket(b -> b.bucket(bucket));
        } catch (NoSuchBucketException e) {
            try {
                s3.createBucket(b -> b.bucket(bucket));
            } catch (BucketAlreadyOwnedByYouException ignored) {
                // video-service made it first
            }
        }
    }

    /** Asks storage to POST an s3:ObjectCreated:* event to the target for every object created under uploads/. */
    private void notifyOnUploads(String targetArn) {
        var uploads = QueueConfiguration.builder()
                .id("uploads")
                .queueArn(targetArn)
                .events(Event.S3_OBJECT_CREATED)
                .filter(NotificationConfigurationFilter.builder()
                        .key(S3KeyFilter.builder()
                                .filterRules(FilterRule.builder().name(FilterRuleName.PREFIX).value("uploads/").build())
                                .build())
                        .build())
                .build();
        s3.putBucketNotificationConfiguration(b -> b.bucket(bucket)
                .notificationConfiguration(NotificationConfiguration.builder().queueConfigurations(uploads).build()));
    }

    public void download(String key, Path to) {
        s3.getObject(b -> b.bucket(bucket).key(key), to);
    }

    public byte[] read(String key) {
        return s3.getObjectAsBytes(b -> b.bucket(bucket).key(key)).asByteArray();
    }

    public void upload(Path from, String key, String contentType, String cacheControl) {
        s3.putObject(b -> b.bucket(bucket).key(key).contentType(contentType).cacheControl(cacheControl),
                RequestBody.fromFile(from));
    }

    public void put(byte[] bytes, String key, String contentType, String cacheControl) {
        s3.putObject(b -> b.bucket(bucket).key(key).contentType(contentType).cacheControl(cacheControl),
                RequestBody.fromBytes(bytes));
    }

    public void copy(String from, String to, String contentType) {
        s3.copyObject(b -> b.sourceBucket(bucket).sourceKey(from).destinationBucket(bucket).destinationKey(to)
                .contentType(contentType).cacheControl(IMMUTABLE)
                .metadataDirective(MetadataDirective.REPLACE));
    }

    /** Deletes every object under {@code prefix} (the pipeline's work files, once the video is published). */
    public void deletePrefix(String prefix) {
        for (var page : s3.listObjectsV2Paginator(b -> b.bucket(bucket).prefix(prefix))) {
            if (page.contents().isEmpty()) {
                continue;
            }
            var keys = page.contents().stream()
                    .map(o -> software.amazon.awssdk.services.s3.model.ObjectIdentifier.builder().key(o.key()).build())
                    .toList();
            s3.deleteObjects(b -> b.bucket(bucket).delete(d -> d.objects(keys).quiet(true)));
        }
    }

    @Override
    public void close() {
        s3.close();
    }
}
