package com.engineeringwithspringboot.youtube.systemtests.support;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * A client uploading a file the way the API tells it to (one presigned PUT, or presigned parts), straight to
 * storage. It counts the body bytes it sends, and can be cut off after a number of bytes: the connection drops in
 * the middle of a request, as on a train going into a tunnel (episode 5).
 */
public final class Uploader {

    /** What an upload attempt sent, and whether it finished (the upload is complete). */
    public record Attempt(UUID id, long bytesSent, boolean finished) {
    }

    private final Api api;

    public Uploader(Api api) {
        this.api = api;
    }

    /** Creates a video and uploads the whole file. */
    public UUID upload(String title, Path file) {
        var attempt = start(title, file, Long.MAX_VALUE);
        if (!attempt.finished()) {
            throw new IllegalStateException("upload didn't finish");
        }
        return attempt.id();
    }

    /** Creates a video and uploads until {@code budget} bytes are sent (the connection drops there). */
    public Attempt start(String title, Path file, long budget) {
        try {
            var created = api.create(title, Files.size(file), "video/x-msvideo");
            var id = UUID.fromString(created.get("id").asString());
            return send(id, created.get("upload"), file, budget);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Creates a video and uploads every part, reporting each, but doesn't ask to complete it; returns its id. */
    public UUID uploadPartsOnly(String title, Path file) {
        try {
            var created = api.create(title, Files.size(file), "video/x-msvideo");
            var id = UUID.fromString(created.get("id").asString());
            send(id, created.get("upload"), file, Long.MAX_VALUE, false);
            return id;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * A new client, knowing only the video's id (a new tab, another device): asks the server where the upload
     * stands and sends what is missing.
     */
    public Attempt resume(UUID id, Path file, long budget) {
        return send(id, api.upload(id), file, budget);
    }

    private Attempt send(UUID id, JsonNode upload, Path file, long budget) {
        return send(id, upload, file, budget, true);
    }

    private Attempt send(UUID id, JsonNode upload, Path file, long budget, boolean complete) {
        try {
            long size = Files.size(file);
            if (upload.get("mode").asString().equals("single-put")) {
                var sent = put(upload.get("url").asString(), upload.get("contentType").asString(), file, 0, size,
                        budget);
                return new Attempt(id, sent.bytes(), sent.etag() != null);
            }
            long partSize = upload.get("partSize").asLong();
            long sentTotal = 0;
            for (var part : upload.withArray("missing")) {
                int n = part.get("partNumber").asInt();
                long offset = (n - 1) * partSize;
                long length = Math.min(partSize, size - offset);
                var sent = put(part.get("url").asString(), null, file, offset, length, budget - sentTotal);
                sentTotal += sent.bytes();
                if (sent.etag() == null) {
                    return new Attempt(id, sentTotal, false);
                }
                api.reportPart(id, n, sent.etag());
            }
            if (complete) {
                api.complete(id);
            }
            return new Attempt(id, sentTotal, complete);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private record Sent(long bytes, String etag) {
    }

    /** PUTs {@code length} bytes of the file from {@code offset}; past {@code budget} bytes the connection drops. */
    private static Sent put(String url, String contentType, Path file, long offset, long length, long budget)
            throws IOException {
        var connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
        connection.setRequestMethod("PUT");
        connection.setDoOutput(true);
        connection.setFixedLengthStreamingMode(length);
        if (contentType != null) {
            connection.setRequestProperty("Content-Type", contentType);
        }
        long sent = 0;
        var out = connection.getOutputStream();
        try (var in = new RandomAccessFile(file.toFile(), "r")) {
            in.seek(offset);
            var buffer = new byte[64 * 1024];
            while (sent < length) {
                int n = (int) Math.min(buffer.length, length - sent);
                if (sent + n > budget) {
                    n = (int) Math.max(0, budget - sent);
                    in.readFully(buffer, 0, n);
                    out.write(buffer, 0, n);
                    out.flush();
                    sent += n;
                    connection.disconnect();          // the connection drops mid-request
                    return new Sent(sent, null);
                }
                in.readFully(buffer, 0, n);
                out.write(buffer, 0, n);
                sent += n;
            }
        }
        out.close();
        int status = connection.getResponseCode();
        if (status / 100 != 2) {
            var error = connection.getErrorStream();
            throw new IllegalStateException("PUT " + url + " -> " + status + " "
                    + (error == null ? "" : new String(error.readAllBytes())));
        }
        return new Sent(sent, connection.getHeaderField("ETag"));
    }
}
