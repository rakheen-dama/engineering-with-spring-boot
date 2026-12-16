package com.engineeringwithspringboot.newsaggregator.media.store;

import com.engineeringwithspringboot.newsaggregator.media.MediaProperties;
import java.net.URI;
import java.time.Duration;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.BucketAlreadyOwnedByYouException;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;

/**
 * The thumbnails bucket (RustFS locally), readable by anyone: readers load thumbnails through the edge cache,
 * which fetches from it.
 */
@Component
@Lazy       // only the object-storage options use it
class Bucket implements AutoCloseable {

    private final S3Client s3;
    private final MediaProperties.Storage storage;

    Bucket(MediaProperties properties) {
        this.storage = properties.storage();
        this.s3 = S3Client.builder()
                .endpointOverride(storage.endpoint())
                .region(Region.of(storage.region()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(storage.accessKey(), storage.secretKey())))
                .forcePathStyle(true)
                .overrideConfiguration(o -> o.apiCallAttemptTimeout(Duration.ofSeconds(5))
                        .apiCallTimeout(Duration.ofSeconds(15)))
                .build();
        ensureExists();
    }

    private void ensureExists() {
        try {
            s3.headBucket(b -> b.bucket(storage.bucket()));
        } catch (NoSuchBucketException e) {
            try {
                s3.createBucket(b -> b.bucket(storage.bucket()));
            } catch (BucketAlreadyOwnedByYouException ignored) {
                // another instance made it
            }
        }
        s3.putBucketPolicy(p -> p.bucket(storage.bucket()).policy("""
                {"Version":"2012-10-17","Statement":[{"Effect":"Allow","Principal":{"AWS":["*"]},
                 "Action":["s3:GetObject"],"Resource":["arn:aws:s3:::%s/*"]}]}""".formatted(storage.bucket())));
    }

    /** Stores an object with the caching headers the edge (and browsers) will honour; returns its public URL. */
    URI put(String key, byte[] bytes, String cacheControl) {
        s3.putObject(o -> o.bucket(storage.bucket()).key(key).contentType("image/jpeg").cacheControl(cacheControl),
                RequestBody.fromBytes(bytes));
        return URI.create(storage.publicBaseUrl() + "/" + storage.bucket() + "/" + key);
    }

    @Override
    public void close() {
        s3.close();
    }
}
