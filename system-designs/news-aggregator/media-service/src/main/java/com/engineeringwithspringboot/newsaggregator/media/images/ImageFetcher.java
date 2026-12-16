package com.engineeringwithspringboot.newsaggregator.media.images;

import com.engineeringwithspringboot.newsaggregator.media.MediaProperties;
import com.engineeringwithspringboot.newsaggregator.media.egress.Egress;
import java.net.URI;
import java.time.Duration;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * GETs a publisher's image: from an address {@link Egress} allows, without following redirects, a timeout on every read
 * and a deadline for the whole download, a few attempts with a doubling pause, and a size cap (the body is read up to
 * the cap and no further). A host that never answers costs at most attempts × timeout, then the image is given up on.
 */
@Component
public class ImageFetcher {

    private final RestClient http;
    private final Egress egress;
    private final int attempts;
    private final int maxBytes;
    /** One attempt's deadline for the whole download: twice the per-read timeout. */
    private final Duration total;

    ImageFetcher(MediaProperties properties, RestClient.Builder builder, Egress egress) {
        this.http = builder.requestFactory(Egress.noRedirects(properties.fetchTimeout())).build();
        this.egress = egress;
        this.total = properties.fetchTimeout().multipliedBy(2);
        this.attempts = properties.attempts();
        this.maxBytes = properties.maxImageBytes();
    }

    public byte[] fetch(String imageUrl) {
        URI uri;
        try {
            uri = Egress.within(total, () -> egress.check(imageUrl));    // the host lookup has a deadline too
        } catch (Egress.Refused | Egress.DeadlineExceeded e) {
            throw new ImageUnavailable("refused " + imageUrl + ": " + e.getMessage(), e);     // not retried
        }
        RuntimeException last = null;
        var pause = Duration.ofMillis(500);
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                var bytes = Egress.within(total, () -> http.get().uri(uri).exchange((request, response) -> {
                    if (response.getStatusCode().value() != 200) {
                        throw new IllegalStateException("GET " + imageUrl + " answered " + response.getStatusCode());
                    }
                    return Egress.read(response.getBody(), maxBytes);
                }));
                if (bytes.length == 0 || bytes.length > maxBytes) {
                    throw new ImageUnavailable("image of " + bytes.length + " bytes (at most " + maxBytes + ")", null);
                }
                return bytes;
            } catch (ImageUnavailable e) {
                throw e;
            } catch (RuntimeException e) {
                last = e;
                if (attempt < attempts) {
                    sleep(pause);
                    pause = pause.multipliedBy(2);
                }
            }
        }
        throw new ImageUnavailable("could not fetch " + imageUrl + " in " + attempts + " attempts", last);
    }

    private static void sleep(Duration pause) {
        try {
            Thread.sleep(pause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
