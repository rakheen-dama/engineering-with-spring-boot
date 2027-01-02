package com.engineeringwithspringboot.showcase.instagram.post.drafts;

import com.engineeringwithspringboot.showcase.instagram.post.PostProperties;
import com.engineeringwithspringboot.showcase.instagram.post.support.OutageLog;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.http.SdkHttpClient;
import software.amazon.awssdk.http.apache5.Apache5HttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.ListPartsRequest;
import software.amazon.awssdk.services.s3.model.NoSuchUploadException;
import software.amazon.awssdk.services.s3.model.Part;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * {@code uploads/<draft id>} in storage (contracts/media.md): opening an upload, what it has, putting the file together,
 * and signed addresses for single parts. The bytes never come through here. A call gets 2 s a try and 5 s in all;
 * opening gets one try.
 */
@Component
class Storage implements AutoCloseable {

    /** Storage doesn't answer, or not in time. What it did, if anything, isn't known. */
    static final class Away extends RuntimeException {
        Away(Throwable cause) {
            super("storage isn't answering", cause, false, false);
        }
    }

    record StoredPart(String etag, long bytes) {
    }

    record Address(int part, String url) {

        /** Without the address: it is a permission. */
        @Override
        public String toString() {
            return "Address[" + part + "]";
        }
    }

    static final Duration ADDRESS_VALID = Duration.ofHours(1);
    private static final Duration TRY = Duration.ofSeconds(2);
    private static final Duration IN_ALL = Duration.ofSeconds(5);
    private static final int NOT_THERE = 404;
    private static final int NOT_NOW = 429;
    private static final int NOT_ALLOWED = 403;            // our own key: storage is still starting, or set up wrong

    private final OutageLog log = new OutageLog(LoggerFactory.getLogger(Storage.class), "storage");
    private final SdkHttpClient http;                  // shared by both
    private final S3Client s3;
    private final S3Client once;                       // for what must not be repeated by itself
    private final S3Presigner signer;
    private final String bucket;

    Storage(PostProperties properties) {
        var storage = properties.storage();
        var key = StaticCredentialsProvider.create(AwsBasicCredentials.create(storage.accessKey(), storage.secretKey()));
        this.bucket = storage.bucket();
        this.http = Apache5HttpClient.builder().maxConnections(100)
                .connectionTimeout(Duration.ofSeconds(1)).connectionAcquisitionTimeout(Duration.ofSeconds(1)).build();
        this.s3 = client(storage, key, o -> o.apiCallAttemptTimeout(TRY).apiCallTimeout(IN_ALL));
        this.once = client(storage, key, o -> o.apiCallTimeout(IN_ALL).retryStrategy(AwsRetryStrategy.doNotRetry()));
        this.signer = S3Presigner.builder()
                .endpointOverride(properties.uploadBaseUrl()).region(Region.of(storage.region())).credentialsProvider(key)
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build();
    }

    private S3Client client(PostProperties.Storage storage, AwsCredentialsProvider key,
                            Consumer<ClientOverrideConfiguration.Builder> limits) {
        return S3Client.builder()
                .endpointOverride(storage.endpoint()).region(Region.of(storage.region())).credentialsProvider(key)
                .forcePathStyle(true)
                // Every other S3 understands requests without the newer checksums; parts get none from the browser either.
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
                .httpClient(http).overrideConfiguration(limits)
                .build();
    }

    /**
     * Opens an upload and says what storage calls it. One try with all the time there is: storage opens another one each time
     * it is asked, and nobody would know the one whose answer got lost.
     */
    String open(String draft) {
        return ask(() -> once.createMultipartUpload(r -> r.bucket(bucket).key(key(draft))).uploadId());
    }

    /** Every part storage has, by number. Empty: it knows no such upload (any more). */
    Optional<Map<Integer, StoredPart>> parts(String draft, String uploadId) {
        return ask(() -> {
            try {
                var parts = new TreeMap<Integer, StoredPart>();
                s3.listPartsPaginator(of(draft, uploadId)).parts().forEach(part -> parts.put(part.partNumber(), stored(part)));
                return Optional.of(parts);
            } catch (NoSuchUploadException e) {
                return Optional.empty();
            }
        });
    }

    Optional<StoredPart> part(String draft, String uploadId, int number) {
        return ask(() -> {
            try {
                return s3.listParts(of(draft, uploadId).toBuilder().partNumberMarker(number - 1).maxParts(1).build()).parts()
                        .stream().filter(part -> part.partNumber() == number).findFirst().map(Storage::stored);
            } catch (NoSuchUploadException e) {
                return Optional.empty();
            }
        });
    }

    /**
     * Puts the file together from these parts. Storage may take long for that, so the caller says how long it waits.
     * False: there is no such upload any more, so somebody else has done it, or discarded it.
     */
    boolean finish(String draft, String uploadId, Map<Integer, StoredPart> parts, Duration atMost) {
        var all = parts.entrySet().stream()
                .map(part -> CompletedPart.builder().partNumber(part.getKey()).eTag(part.getValue().etag()).build()).toList();
        return ask(() -> {
            try {
                s3.completeMultipartUpload(r -> r.bucket(bucket).key(key(draft)).uploadId(uploadId)
                        .multipartUpload(m -> m.parts(all))
                        .overrideConfiguration(o -> o.apiCallAttemptTimeout(atMost).apiCallTimeout(atMost)));
                return true;
            } catch (NoSuchUploadException e) {
                return false;
            }
        });
    }

    /** Whether the whole file is there. Real S3 answers 403 and not 404 to whoever may not list: if it is our key, the next question says so. */
    boolean hasFile(String draft) {
        return ask(() -> {
            try {
                s3.headObject(r -> r.bucket(bucket).key(key(draft)));
                return true;
            } catch (S3Exception e) {
                if (e.statusCode() == NOT_THERE || e.statusCode() == NOT_ALLOWED) {
                    return false;
                }
                throw e;
            }
        });
    }

    /** Throws the parts away. Fine if there are none any more. */
    boolean abort(String draft, String uploadId) {
        return ask(() -> {
            try {
                s3.abortMultipartUpload(r -> r.bucket(bucket).key(key(draft)).uploadId(uploadId));
                return true;
            } catch (NoSuchUploadException e) {
                return false;
            }
        });
    }

    /** Where this part's bytes go: the upload door, signed for this part and its exact length. Storage isn't asked. */
    Address address(Draft draft, int part) {
        return new Address(part, signer.presignUploadPart(s -> s.signatureDuration(ADDRESS_VALID)
                .uploadPartRequest(r -> r.bucket(bucket).key(key(draft.id())).uploadId(draft.uploadId()).partNumber(part)
                        .contentLength(Parts.size(draft.sizeBytes(), part))))
                .url().toExternalForm());
    }

    /** ETags are compared without the quotes that HTTP puts around them. */
    static String etag(String etag) {
        return etag.replace("\"", "");
    }

    private ListPartsRequest of(String draft, String uploadId) {
        return ListPartsRequest.builder().bucket(bucket).key(key(draft)).uploadId(uploadId).build();
    }

    private static String key(String draft) {
        return "uploads/" + draft;
    }

    private static StoredPart stored(Part part) {
        return new StoredPart(etag(part.eTag()), part.size());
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
            if (e.statusCode() >= 500 || e.statusCode() == NOT_NOW || e.statusCode() == NOT_ALLOWED) {
                log.failed(e);
                throw new Away(e);
            }
            throw e;
        }
    }

    @Override
    public void close() {
        signer.close();
        s3.close();
        once.close();
        http.close();
    }
}
