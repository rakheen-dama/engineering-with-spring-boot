package com.engineeringwithspringboot.strava.activity.archive;

import com.engineeringwithspringboot.strava.activity.ActivityProperties;
import com.engineeringwithspringboot.strava.activity.domain.Activity;
import com.engineeringwithspringboot.strava.activity.domain.GpsPoint;
import com.engineeringwithspringboot.strava.activity.route.Partitions;
import com.engineeringwithspringboot.strava.activity.route.RouteCodec;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.BucketAlreadyOwnedByYouException;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;

/**
 * Old routes in object storage (S3's API; RustFS locally), one object per route, the same bytes as in Postgres. The
 * object's key follows from the activity, so copying a route twice writes the same object.
 */
@Component
public class ArchiveStorage implements AutoCloseable {

    private final S3Client s3;
    private final String bucket;

    ArchiveStorage(ActivityProperties properties) {
        var storage = properties.storage();
        this.bucket = storage.bucket();
        this.s3 = S3Client.builder()
                .endpointOverride(storage.endpoint())
                .region(Region.of(storage.region()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(storage.accessKey(), storage.secretKey())))
                .forcePathStyle(true)
                .overrideConfiguration(o -> o.apiCallAttemptTimeout(Duration.ofSeconds(1))
                        .apiCallTimeout(Duration.ofSeconds(4)))       // under the gateway's 5 s read timeout
                .build();
    }

    void ensureBucket() {
        try {
            s3.headBucket(b -> b.bucket(bucket));
        } catch (NoSuchBucketException e) {
            try {
                s3.createBucket(b -> b.bucket(bucket));
            } catch (BucketAlreadyOwnedByYouException ignored) {
                // another instance made it first
            }
        }
    }

    void put(LocalDate month, String athleteId, UUID activityId, byte[] route) {
        s3.putObject(p -> p.bucket(bucket).key(key(month, athleteId, activityId)), RequestBody.fromBytes(route));
    }

    byte[] get(LocalDate month, String athleteId, UUID activityId) {
        return s3.getObjectAsBytes(g -> g.bucket(bucket).key(key(month, athleteId, activityId))).asByteArray();
    }

    void delete(LocalDate month, String athleteId, UUID activityId) {
        s3.deleteObject(d -> d.bucket(bucket).key(key(month, athleteId, activityId)));
    }

    public List<GpsPoint> read(Activity activity) {
        return RouteCodec.decode(get(Partitions.monthOf(activity), activity.athleteId(), activity.id()));
    }

    public void delete(Activity activity) {
        delete(Partitions.monthOf(activity), activity.athleteId(), activity.id());
    }

    private static String key(LocalDate month, String athleteId, UUID activityId) {
        return "%tY-%<tm/%s/%s".formatted(month, athleteId, activityId);
    }

    @Override
    public void close() {
        s3.close();
    }
}
