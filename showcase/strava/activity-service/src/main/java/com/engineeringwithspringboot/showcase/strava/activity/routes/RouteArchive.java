package com.engineeringwithspringboot.showcase.strava.activity.routes;

import com.engineeringwithspringboot.showcase.strava.activity.ActivityProperties;
import com.engineeringwithspringboot.showcase.strava.activity.support.Deadline;
import com.engineeringwithspringboot.showcase.strava.activity.support.OutageLog;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.AwsRequestOverrideConfiguration;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.SdkHttpClient;
import software.amazon.awssdk.http.apache5.Apache5HttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * Old routes in object storage, one object each with the same bytes as in Postgres. Its key follows from the activity, so
 * copying a route twice writes the same object.
 */
@Component
public class RouteArchive implements AutoCloseable {

    /** Storage doesn't answer, or not in time. */
    public static final class Away extends RuntimeException {
        Away(Throwable cause) {
            super("storage isn't answering", cause, false, false);
        }
    }

    private static final int NOT_NOW = 429;

    private final OutageLog log = new OutageLog(LoggerFactory.getLogger(RouteArchive.class), "storage");
    private final SdkHttpClient http;
    private final S3Client s3;
    private final String bucket;
    private final Duration timeout;

    RouteArchive(ActivityProperties properties) {
        var storage = properties.storage();
        this.bucket = storage.bucket();
        this.timeout = storage.timeout();
        this.http = Apache5HttpClient.builder().maxConnections(100).connectionTimeout(storage.attemptTimeout())
                .connectionAcquisitionTimeout(storage.attemptTimeout()).build();
        this.s3 = S3Client.builder()
                .endpointOverride(storage.endpoint()).region(Region.of(storage.region()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(storage.accessKey(), storage.secretKey())))
                .forcePathStyle(true)
                // Every other S3 understands requests without the newer checksums.
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
                .httpClient(http).overrideConfiguration(o -> o.apiCallAttemptTimeout(storage.attemptTimeout()))
                .build();
    }

    public void put(LocalDate month, String athleteId, UUID activityId, byte[] route) {
        ask(() -> s3.putObject(r -> r.bucket(bucket).key(key(month, athleteId, activityId)).overrideConfiguration(within(timeout)),
                RequestBody.fromBytes(route)));
    }

    /** Empty if there is none. */
    public Optional<byte[]> get(LocalDate month, String athleteId, UUID activityId) {
        return ask(() -> {
            try {
                return Optional.of(s3.getObjectAsBytes(r -> r.bucket(bucket).key(key(month, athleteId, activityId))
                        .overrideConfiguration(within(timeout))).asByteArrayUnsafe());
            } catch (NoSuchKeyException e) {
                return Optional.empty();
            }
        });
    }

    /** Fine if there is none. */
    public void delete(LocalDate month, String athleteId, UUID activityId) {
        delete(month, athleteId, activityId, timeout);
    }

    public void delete(LocalDate month, String athleteId, UUID activityId, Duration atMost) {
        ask(() -> s3.deleteObject(r -> r.bucket(bucket).key(key(month, athleteId, activityId)).overrideConfiguration(within(atMost))));
    }

    private static String key(LocalDate month, String athleteId, UUID activityId) {
        return "%tY-%<tm/%s/%s".formatted(month, athleteId, activityId);
    }

    /** In all, however many tries: never more than the request has left. */
    private static Consumer<AwsRequestOverrideConfiguration.Builder> within(Duration atMost) {
        return o -> o.apiCallTimeout(Duration.ofMillis(Math.min(atMost.toMillis(), Deadline.millisLeft())));
    }

    private <T> T ask(Supplier<T> call) {
        try {
            var answer = call.get();
            log.answered();
            return answer;
        } catch (SdkClientException e) {
            log.failed(e);
            throw new Away(e);
        } catch (S3Exception e) {
            // Also while it starts or isn't set up right: it doesn't know our key or has no bucket yet.
            if (e.statusCode() >= 500 || e.statusCode() == NOT_NOW || e.statusCode() == 403 || e.statusCode() == 404) {
                log.failed(e);
                throw new Away(e);
            }
            throw e;
        }
    }

    @Override
    public void close() {
        s3.close();
        http.close();
    }
}
