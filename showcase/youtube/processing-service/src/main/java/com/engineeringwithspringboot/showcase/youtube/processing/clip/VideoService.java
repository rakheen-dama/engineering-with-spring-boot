package com.engineeringwithspringboot.showcase.youtube.processing.clip;

import com.engineeringwithspringboot.showcase.youtube.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.ClipTasks.Published;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.ClipTasks.Start;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Reason;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Away;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Link;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * video-service's internal API (contracts/openapi/internal-api.yaml). Every call may be made again, but the caller does that,
 * not this. No answer and 5xx are {@link Away}; a 4xx is a bug on one of the two sides, and asking again won't cure it.
 */
@Component
public class VideoService {

    private static final Logger log = LoggerFactory.getLogger(VideoService.class);

    record Refusal(Reason reason, String text, Processing processing) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Waiting(UUID clipId, Instant uploadedAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Page(List<Waiting> items, String next) {
    }

    private record Asking(String run) {
    }

    private final Link link = new Link("video-service");
    private final RestClient http;
    private final Duration maxLength;

    VideoService(RestClient.Builder builder, ProcessingProperties properties) {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(1)).build());
        factory.setReadTimeout(Duration.ofSeconds(2));
        this.http = builder.baseUrl(properties.videoService().url().toString()).requestFactory(factory)
                .defaultHeader("X-Caller-Token", properties.videoService().token()).build();
        this.maxLength = properties.media().maxClipLength();
    }

    /** @param run counted once, however often it asks */
    Start mayIStart(String clipId, String run) {
        return ask(() -> http.post().uri("/internal/clips/{id}/start", clipId).body(new Asking(run)).retrieve().body(Start.class));
    }

    Void published(String clipId, Published clip) {
        ask(() -> http.put().uri("/internal/clips/{id}/published", clipId).body(clip).retrieve().toBodilessEntity());
        return null;
    }

    Void refused(String clipId, Reason reason, Processing processing) {
        var refusal = new Refusal(reason, reason.text(maxLength), processing);
        ask(() -> http.put().uri("/internal/clips/{id}/refused", clipId).body(refusal).retrieve().toBodilessEntity());
        return null;
    }

    /**
     * Clips that nobody seems to be working on, a page of them.
     *
     * @param after the page before's {@code next}; null for the first
     */
    public Page waiting(String after) {
        return ask(() -> (after == null ? http.get().uri("/internal/clips/waiting")
                : http.get().uri("/internal/clips/waiting?after={after}", after)).retrieve().body(Page.class));
    }

    private <T> T ask(Supplier<T> call) {
        try {
            var answer = call.get();
            link.answered();
            if (answer == null) {
                throw Failures.bug("video-service answered without a body");
            }
            return answer;
        } catch (HttpClientErrorException e) {
            link.answered();
            log.error("video-service refused a call: {}", e.getStatusCode());
            int status = e.getStatusCode().value();
            var message = "video-service refused the call with " + status;
            throw status == 404 || status == 409 ? Failures.unwanted(message) : Failures.bug(message);
        } catch (RestClientException e) {
            link.failed(e.getClass().getSimpleName());
            throw new Away("video-service");
        }
    }
}
