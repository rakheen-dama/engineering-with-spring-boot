package com.engineeringwithspringboot.youtube.video.storage;

import com.engineeringwithspringboot.youtube.video.VideoProperties;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.BucketAlreadyOwnedByYouException;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.NoSuchUploadException;
import software.amazon.awssdk.services.s3.model.Part;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * The videos bucket (RustFS locally). video-service owns {@code uploads/}; processing-service writes {@code work/}
 * and {@code media/}. Presigned URLs name the endpoint a client reaches ({@code storage.public-endpoint}): the
 * signature covers the host. Every call has a timeout (completing an upload a longer one) and the SDK retries it.
 */
@Component
public class Storage implements AutoCloseable {

    private final S3Client s3;
    private final S3Presigner presigner;
    private final String bucket;

    public Storage(VideoProperties properties) {
        var storage = properties.storage();
        var credentials = StaticCredentialsProvider.create(
                AwsBasicCredentials.create(storage.accessKey(), storage.secretKey()));
        this.bucket = storage.bucket();
        this.s3 = S3Client.builder()
                .endpointOverride(storage.endpoint())
                .region(Region.of(storage.region()))
                .credentialsProvider(credentials)
                .forcePathStyle(true)
                .overrideConfiguration(o -> o.apiCallAttemptTimeout(Duration.ofSeconds(2))
                        .apiCallTimeout(Duration.ofSeconds(8)))
                .build();
        this.presigner = S3Presigner.builder()
                .endpointOverride(storage.publicEndpoint())
                .region(Region.of(storage.region()))
                .credentialsProvider(credentials)
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build();
        ensureBucket();
    }

    /**
     * Creates the bucket if it is missing. Published media ({@code media/}) is readable by anyone: viewers and the
     * edge fetch it without credentials. In production the bucket would stay private and only the CDN could read it
     * (origin access control); locally, origin streaming (episode 8's ❌) needs it open.
     */
    private void ensureBucket() {
        try {
            s3.headBucket(b -> b.bucket(bucket));
        } catch (NoSuchBucketException e) {
            try {
                s3.createBucket(b -> b.bucket(bucket));
            } catch (BucketAlreadyOwnedByYouException ignored) {
                // processing-service made it first
            }
        }
        s3.putBucketPolicy(p -> p.bucket(bucket).policy("""
                {"Version":"2012-10-17","Statement":[{"Effect":"Allow","Principal":{"AWS":["*"]},
                 "Action":["s3:GetObject"],"Resource":["arn:aws:s3:::%s/media/*"]}]}""".formatted(bucket)));
    }

    public String bucket() {
        return bucket;
    }

    public String presignPut(String key, String contentType, Duration ttl) {
        return presigner.presignPutObject(p -> p.signatureDuration(ttl)
                        .putObjectRequest(r -> r.bucket(bucket).key(key).contentType(contentType)))
                .url().toExternalForm();
    }

    public String createMultipartUpload(String key, String contentType) {
        return s3.createMultipartUpload(b -> b.bucket(bucket).key(key).contentType(contentType)).uploadId();
    }

    public String presignPart(String key, String uploadId, int partNumber, Duration ttl) {
        return presigner.presignUploadPart(p -> p.signatureDuration(ttl)
                        .uploadPartRequest(r -> r.bucket(bucket).key(key).uploadId(uploadId).partNumber(partNumber)))
                .url().toExternalForm();
    }

    /** The parts storage holds for an upload, by part number: storage's word, used to check what a client reports. */
    public Map<Integer, Part> listParts(String key, String uploadId) {
        try {
            return s3.listPartsPaginator(b -> b.bucket(bucket).key(key).uploadId(uploadId)).parts().stream()
                    .collect(Collectors.toMap(Part::partNumber, p -> p));
        } catch (NoSuchUploadException e) {
            return Map.of();
        }
    }

    public void completeMultipartUpload(String key, String uploadId, List<CompletedPart> parts) {
        // Storage assembles the object before it answers: for a large one that takes longer than other calls.
        s3.completeMultipartUpload(b -> b.bucket(bucket).key(key).uploadId(uploadId)
                .multipartUpload(m -> m.parts(parts))
                .overrideConfiguration(o -> o.apiCallAttemptTimeout(Duration.ofMinutes(2))
                        .apiCallTimeout(Duration.ofMinutes(5))));
    }

    public void abortMultipartUpload(String key, String uploadId) {
        try {
            s3.abortMultipartUpload(b -> b.bucket(bucket).key(key).uploadId(uploadId));
        } catch (NoSuchUploadException ignored) {
            // already gone
        }
    }

    /** The object's size, if it exists. */
    public Optional<Long> size(String key) {
        try {
            return Optional.of(s3.headObject(b -> b.bucket(bucket).key(key)).contentLength());
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        }
    }

    /** Strips the quotes S3 puts around an ETag (clients see {@code "abc"}, some send {@code abc}). */
    public static String etag(String etag) {
        return etag == null ? null : etag.replace("\"", "");
    }

    @Override
    public void close() {
        presigner.close();
        s3.close();
    }
}
