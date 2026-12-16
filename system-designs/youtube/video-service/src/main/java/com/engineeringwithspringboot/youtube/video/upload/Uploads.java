package com.engineeringwithspringboot.youtube.video.upload;

import com.engineeringwithspringboot.youtube.video.VideoProperties;
import com.engineeringwithspringboot.youtube.video.metadata.MetadataCache;
import com.engineeringwithspringboot.youtube.video.metadata.Video;
import com.engineeringwithspringboot.youtube.video.metadata.Video.Status;
import com.engineeringwithspringboot.youtube.video.metadata.Videos;
import com.engineeringwithspringboot.youtube.video.storage.Storage;
import com.engineeringwithspringboot.youtube.video.web.ApiErrors.Conflict;
import com.engineeringwithspringboot.youtube.video.web.ApiErrors.NotFound;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.NoSuchUploadException;

/**
 * Uploads go straight from the client to object storage on presigned URLs; video-service never sees the bytes.
 * Episode 5 chooses how ({@code video.upload.mode}):
 * <ul>
 *   <li>{@code single-put} ❌: one presigned PUT for the whole file. A dropped connection loses everything sent, and
 *       the client starts again from byte 0.</li>
 *   <li>{@code multipart}: the file in parts, each on its own presigned URL. The client reports each part's ETag;
 *       the server checks it against storage (ListParts) and records it. A client that lost its own state (a new
 *       tab, another device) asks which parts are missing and uploads only those.</li>
 * </ul>
 * Either way, storage announces the finished object (a bucket event) and processing starts from that.
 */
@Service
public class Uploads {

    private static final Logger log = LoggerFactory.getLogger(Uploads.class);

    /** S3's limit: at most 10,000 parts per upload. */
    private static final int MAX_PARTS = 10_000;

    private final Videos videos;
    private final Storage storage;
    private final MetadataCache cache;
    private final VideoProperties.Upload settings;

    private final UploadHooks hooks;

    public Uploads(Videos videos, Storage storage, MetadataCache cache, VideoProperties properties,
                   ObjectProvider<UploadHooks> hooks) {
        this.videos = videos;
        this.storage = storage;
        this.cache = cache;
        this.settings = properties.upload();
        this.hooks = hooks.getIfAvailable(() -> UploadHooks.NONE);
    }

    public record PartUrl(int partNumber, String url) {
    }

    /**
     * How to upload (or go on uploading) a video. {@code single-put}: {@code url}. {@code multipart}: the part size,
     * the parts storage already holds, and a URL for each missing one.
     */
    public record Instructions(String mode, String contentType, String url, Long partSize, Integer partCount,
                               List<Integer> uploaded, List<PartUrl> missing) {
    }

    public record Created(UUID id, Instructions upload) {
    }

    public Created create(String title, long sizeBytes, String contentType) {
        if (sizeBytes <= 0) {
            throw new Conflict("sizeBytes must be positive");
        }
        var id = UUID.randomUUID();
        var key = Video.sourceKey(id);
        Video video;
        if (settings.mode().equals("multipart")) {
            long partSize = Math.max(settings.partSize().toBytes(), ceilDiv(sizeBytes, MAX_PARTS));
            var uploadId = storage.createMultipartUpload(key, contentType);
            video = new Video(id, title, Status.UPLOADING, sizeBytes, "multipart", partSize, uploadId, null, null,
                    null);
        } else {
            video = new Video(id, title, Status.UPLOADING, sizeBytes, "single-put", null, null, null, null, null);
        }
        videos.insert(video);
        return new Created(id, instructions(video, contentType, Set.of()));
    }

    /** Where an upload stands, for a client resuming it with nothing but the video's id. */
    public Instructions resume(UUID id, String contentType) {
        var video = uploading(id);
        var uploaded = videos.parts(id).stream().map(Videos.Part::partNumber).collect(Collectors.toSet());
        return instructions(video, contentType, uploaded);
    }

    /**
     * The client says part {@code partNumber} arrived with {@code etag}. Checked against storage before it is
     * recorded: the part must be there, with that ETag and the size this part must have.
     */
    public void reportPart(UUID id, int partNumber, String etag) {
        var video = uploading(id);
        if (video.uploadId() == null) {
            throw new Conflict("not a multipart upload");
        }
        int count = partCount(video);
        if (partNumber < 1 || partNumber > count) {
            throw new Conflict("part " + partNumber + " is not in 1.." + count);
        }
        var stored = storage.listParts(video.sourceKey(), video.uploadId()).get(partNumber);
        if (stored == null) {
            throw new Conflict("storage holds no part " + partNumber);
        }
        if (!Storage.etag(stored.eTag()).equals(Storage.etag(etag))) {
            throw new Conflict("part " + partNumber + " has ETag " + stored.eTag() + ", not " + etag);
        }
        long expected = partSize(video, partNumber);
        if (stored.size() != expected) {
            throw new Conflict("part " + partNumber + " has " + stored.size() + " bytes, not " + expected);
        }
        videos.recordPart(id, partNumber, Storage.etag(stored.eTag()), stored.size());
    }

    /**
     * Completes a multipart upload from the server's own record of its parts; storage then announces the object. The
     * upload is claimed first (COMPLETING), so the abandoned-upload sweep can't abandon it while storage assembles it;
     * if completing fails, it goes back to UPLOADING and the client may try again.
     */
    public void complete(UUID id) {
        var video = videos.find(id).orElseThrow(() -> new NotFound("no video " + id));
        if (video.uploadId() == null) {
            throw new Conflict("not a multipart upload");
        }
        var parts = videos.parts(id);
        int count = partCount(video);
        if (parts.size() != count) {
            var have = parts.stream().map(Videos.Part::partNumber).collect(Collectors.toSet());
            var missing = new ArrayList<Integer>();
            for (int n = 1; n <= count; n++) {
                if (!have.contains(n)) {
                    missing.add(n);
                }
            }
            throw new Conflict("parts missing: " + missing);
        }
        if (!videos.claimCompletion(id)) {
            throw new Conflict("video " + id + " is " + video.status() + ", not UPLOADING");
        }
        cache.changed(id);
        boolean completed = false;
        try {
            storage.completeMultipartUpload(video.sourceKey(), video.uploadId(), parts.stream()
                    .map(p -> CompletedPart.builder().partNumber(p.partNumber()).eTag(p.etag()).build())
                    .toList());
            completed = true;
        } catch (NoSuchUploadException e) {
            // Completed already (a retried request, or an attempt that timed out here but succeeded in storage).
            completed = storage.size(video.sourceKey()).isPresent();
            if (!completed) {
                throw e;
            }
        } finally {
            if (!completed) {                          // every way out but success hands the upload back
                videos.releaseCompletion(id);
                cache.changed(id);
            }
        }
    }

    /**
     * Aborts uploads nobody has touched for {@code abandon-after} (no part reported, no completion): their parts stay
     * in storage (and are billed) until the upload is completed or aborted. A video whose object exists is left
     * alone: it was uploaded, and processing will pick it up. Every change is conditional on the row being as the
     * sweep read it (status and updated_at), so a completion or a part report in between wins. A completion claimed
     * that long ago and never finished goes back to UPLOADING (its process died). An abandoned upload keeps its upload
     * id until the abort succeeds: an abort that fails is retried by the next sweep.
     */
    public int abandonStale() {
        int abandoned = 0;
        for (var video : videos.uploadingSince(Instant.now().minus(settings.abandonAfter()))) {
            try {
                if (video.status() != Status.ABANDONED && storage.size(video.sourceKey()).isPresent()) {
                    continue;                              // uploaded: processing picks it up
                }
                if (video.status() == Status.COMPLETING) {
                    if (videos.releaseStaleCompletion(video.id(), video.updatedAt())) {
                        cache.changed(video.id());
                    }
                    continue;
                }
                if (video.status() == Status.UPLOADING) {
                    hooks.beforeAbandon(video.id());
                    if (!videos.abandon(video.id(), video.updatedAt())) {
                        continue;
                    }
                    cache.changed(video.id());
                    abandoned++;
                }
                if (video.uploadId() != null) {
                    hooks.beforeAbort(video.id());
                    storage.abortMultipartUpload(video.sourceKey(), video.uploadId());
                    videos.partsAborted(video.id());
                }
            } catch (RuntimeException e) {
                log.warn("Video {}: abandoning its upload failed; the next sweep tries again", video.id(), e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return abandoned;
            }
        }
        return abandoned;
    }

    private Video uploading(UUID id) {
        var video = videos.find(id).orElseThrow(() -> new NotFound("no video " + id));
        if (video.status() != Status.UPLOADING) {
            throw new Conflict("video " + id + " is " + video.status() + ", not UPLOADING");
        }
        return video;
    }

    private Instructions instructions(Video video, String contentType, Set<Integer> uploaded) {
        var type = contentType == null ? "application/octet-stream" : contentType;
        if (video.uploadId() == null) {
            return new Instructions("single-put", type, storage.presignPut(video.sourceKey(), type, settings.urlTtl()),
                    null, null, List.of(), List.of());
        }
        int count = partCount(video);
        var missing = new ArrayList<PartUrl>();
        for (int n = 1; n <= count; n++) {
            if (!uploaded.contains(n)) {
                missing.add(new PartUrl(n, storage.presignPart(video.sourceKey(), video.uploadId(), n,
                        settings.urlTtl())));
            }
        }
        return new Instructions("multipart", type, null, video.partSize(), count,
                uploaded.stream().sorted().toList(), missing);
    }

    private static int partCount(Video video) {
        return (int) ceilDiv(video.sizeBytes(), video.partSize());
    }

    private static long partSize(Video video, int partNumber) {
        int count = partCount(video);
        return partNumber < count ? video.partSize() : video.sizeBytes() - video.partSize() * (count - 1);
    }

    private static long ceilDiv(long a, long b) {
        return (a + b - 1) / b;
    }
}
