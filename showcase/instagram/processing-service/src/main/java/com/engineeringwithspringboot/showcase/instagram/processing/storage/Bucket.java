package com.engineeringwithspringboot.showcase.instagram.processing.storage;

import com.engineeringwithspringboot.showcase.instagram.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Away;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Gone;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Interrupted;
import com.engineeringwithspringboot.showcase.instagram.processing.support.OutageLog;
import java.nio.file.Path;
import java.time.Duration;
import java.util.function.Supplier;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy;
import software.amazon.awssdk.core.exception.AbortedException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.apache5.Apache5HttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * The bucket as this service may use it (contracts/media.md): it reads {@code uploads/}, and reads, writes and deletes
 * {@code work/} and {@code media/}. A call that fails isn't repeated here but by the task it belongs to, so that one place
 * decides how long to go on.
 */
@Component
public class Bucket implements AutoCloseable {

    /** Files never change: the edge and browsers may keep what is published for a year. */
    private static final String FOR_EVER = "public, max-age=31536000, immutable";

    private static final int FORBIDDEN = 403;

    private final OutageLog outages = new OutageLog(LoggerFactory.getLogger(Bucket.class), "storage");
    private final S3Client s3;
    private final String bucket;

    Bucket(ProcessingProperties properties) {
        var storage = properties.storage();
        this.bucket = storage.bucket();
        this.s3 = S3Client.builder()
                .endpointOverride(storage.endpoint())
                .region(Region.of(storage.region()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(storage.accessKey(), storage.secretKey())))
                .forcePathStyle(true)
                .httpClientBuilder(Apache5HttpClient.builder()
                        .connectionTimeout(Duration.ofSeconds(2)).socketTimeout(Duration.ofSeconds(10)))
                .overrideConfiguration(o -> o.apiCallTimeout(Transfers.time(0))
                        .retryStrategy(AwsRetryStrategy.doNotRetry()))
                .build();
    }

    /**
     * @throws Gone when it isn't there
     * @return false, and nothing is fetched, when it has more bytes than {@code most}
     */
    public boolean download(String key, Path to, long most) {
        return ask(() -> {
            long size = size(key);
            if (size > most) {
                return false;
            }
            s3.getObject(b -> b.bucket(bucket).key(key).overrideConfiguration(o -> o.apiCallTimeout(Transfers.time(size))), to);
            return true;
        });
    }

    private long size(String key) {
        try {
            return s3.headObject(b -> b.bucket(bucket).key(key)).contentLength();
        } catch (S3Exception e) {
            if (e.statusCode() == FORBIDDEN && keyIsGood()) {
                throw new Gone();
            }
            throw e;
        }
    }

    /**
     * S3 says "forbidden" of a file that isn't there to whoever may not list its prefix, as we may not with {@code uploads/}. It
     * says the same when our key is wrong, and then it does so here, too.
     */
    private boolean keyIsGood() {
        try {
            s3.listObjectsV2(b -> b.bucket(bucket).prefix(Keys.ALL_WORK).maxKeys(1));
            return true;
        } catch (SdkException e) {
            return false;
        }
    }

    public byte[] read(String key) {
        return ask(() -> s3.getObjectAsBytes(b -> b.bucket(bucket).key(key)).asByteArray());
    }

    public void upload(Path from, String key) {
        put(RequestBody.fromFile(from), key);
    }

    public void write(String text, String key) {
        put(RequestBody.fromString(text), key);
    }

    private void put(RequestBody body, String key) {
        var time = Transfers.time(body.optionalContentLength().orElse(0L));
        ask(() -> s3.putObject(b -> b.bucket(bucket).key(key).contentType(type(key)).cacheControl(FOR_EVER)
                .overrideConfiguration(o -> o.apiCallTimeout(time)), body));
    }

    /** One that isn't there is as good as deleted. */
    public void delete(String key) {
        ask(() -> s3.deleteObject(b -> b.bucket(bucket).key(key)));
    }

    /** Everything below {@code prefix}. */
    public void deleteAll(String prefix) {
        ask(() -> {
            for (var page : s3.listObjectsV2Paginator(b -> b.bucket(bucket).prefix(prefix))) {
                if (!page.contents().isEmpty()) {
                    var keys = page.contents().stream().map(o -> ObjectIdentifier.builder().key(o.key()).build()).toList();
                    var answer = s3.deleteObjects(b -> b.bucket(bucket).delete(d -> d.objects(keys).quiet(true)));
                    if (answer.hasErrors()) {                                      // a 200 all the same
                        throw new StillThere(answer.errors().size() + " files not deleted: " + answer.errors().getFirst().code());
                    }
                }
            }
            return null;
        });
    }

    private static String type(String key) {
        if (key.endsWith(".m3u8")) {
            return "application/vnd.apple.mpegurl";
        }
        if (key.endsWith(".jpg")) {
            return "image/jpeg";
        }
        if (key.endsWith(".webp")) {
            return "image/webp";
        }
        if (key.endsWith(".mkv") || key.endsWith(".mka")) {
            return "video/x-matroska";
        }
        return key.contains("/sound/") ? "audio/mp4" : "video/mp4";
    }

    private <T> T ask(Supplier<T> call) {
        try {
            var answer = call.get();
            outages.answered();
            return answer;
        } catch (AbortedException e) {
            throw new Interrupted();
        } catch (NoSuchKeyException | Gone e) {
            outages.answered();
            throw new Gone();
        } catch (SdkException | StillThere e) {
            if (Thread.currentThread().isInterrupted()) {
                throw new Interrupted();
            }
            outages.failed(e);
            throw new Away("storage");
        }
    }

    private static final class StillThere extends RuntimeException {

        StillThere(String message) {
            super(message, null, false, false);
        }
    }

    @Override
    public void close() {
        s3.close();
    }
}
