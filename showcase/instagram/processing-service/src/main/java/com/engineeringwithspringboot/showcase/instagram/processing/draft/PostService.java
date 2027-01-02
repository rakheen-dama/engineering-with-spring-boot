package com.engineeringwithspringboot.showcase.instagram.processing.draft;

import com.engineeringwithspringboot.showcase.instagram.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.StepTasks.Start;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.StepTasks.Told;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Reason;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Away;
import com.engineeringwithspringboot.showcase.instagram.processing.support.OutageLog;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * post-service's internal API (contracts/openapi/internal-api.yaml). Every call may be made again, but the caller does that, not
 * this. No answer and 5xx are {@link Away}. A 4xx is an answer: about the draft, or about a bug on one of the two sides.
 */
@Component
public class PostService {

    private static final Logger log = LoggerFactory.getLogger(PostService.class);

    private record Asking(String run) {
    }

    private record Ready(Media media) {
    }

    private record Refusal(Reason reason, String text) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Posted(String postId) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Problem(String code, String draftStatus) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Waiting(UUID draftId, Instant uploadedAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Page(List<Waiting> items, String next) {
    }

    private static final String NOT_UPLOADED = "draft-not-uploaded";
    private static final String CLOSED = "draft-closed";
    private static final String NOT_FOUND = "not-found";

    private final OutageLog outages = new OutageLog(log, "post-service");
    private final RestClient http;
    private final JsonMapper json;
    private final Duration longestVideo;

    PostService(RestClient.Builder builder, JsonMapper json, ProcessingProperties properties) {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(1)).build());
        factory.setReadTimeout(Duration.ofSeconds(5));
        this.http = builder.baseUrl(properties.post().url().toString()).requestFactory(factory)
                .defaultHeader("X-Caller-Token", properties.post().token()).build();
        this.json = json;
        this.longestVideo = properties.limits().videoLength();
    }

    /** @param run counted once, however often it asks */
    Start mayIStart(String draftId, String run) {
        try {
            return ask(() -> http.post().uri("/internal/drafts/{id}/start", draftId).body(new Asking(run)).retrieve().body(Start.class));
        } catch (HttpClientErrorException e) {
            throw unexpected(e, problem(e));
        }
    }

    Told ready(String draftId, Media media) {
        return tell(() -> new Told(http.put().uri("/internal/drafts/{id}/ready", draftId).body(new Ready(media)).retrieve()
                .body(Posted.class).postId(), null, false));
    }

    Told refused(String draftId, boolean photo, Reason reason) {
        var refusal = new Refusal(reason, reason.text(photo, longestVideo));
        return tell(() -> {
            http.put().uri("/internal/drafts/{id}/refused", draftId).body(refusal).retrieve().toBodilessEntity();
            return new Told(null, null, true);
        });
    }

    private Told tell(Supplier<Told> call) {
        try {
            return ask(call);
        } catch (HttpClientErrorException e) {
            var problem = problem(e);
            if (e.getStatusCode().value() == 404 && NOT_FOUND.equals(problem.code())) {
                return new Told(null, NOT_FOUND, true);
            }
            if (CLOSED.equals(problem.code())) {
                return new Told(null, CLOSED, Set.of("refused", "discarded").contains(String.valueOf(problem.draftStatus())));
            }
            throw unexpected(e, problem);
        }
    }

    /**
     * Drafts that nobody seems to be working on, a page of them.
     *
     * @param after the page before's {@code next}; null for the first
     */
    public Page waiting(String after) {
        try {
            return ask(() -> (after == null ? http.get().uri("/internal/drafts/waiting")
                    : http.get().uri("/internal/drafts/waiting?after={after}", after)).retrieve().body(Page.class));
        } catch (HttpClientErrorException e) {
            throw unexpected(e, problem(e));
        }
    }

    /** A bug, on one of the two sides; asking again won't cure it. */
    private static RuntimeException unexpected(HttpClientErrorException e, Problem problem) {
        if (NOT_UPLOADED.equals(problem.code())) {
            log.warn("post-service says that a draft with a run isn't uploaded: the run ends, the next one may start");
            return Failures.bug("post-service says that the draft isn't uploaded");
        }
        log.error("post-service refused a call: {}", e.getStatusCode());
        return Failures.bug("post-service refused the call with " + e.getStatusCode().value());
    }

    private Problem problem(HttpClientErrorException e) {
        try {
            var problem = json.readValue(e.getResponseBodyAsByteArray(), Problem.class);
            return problem == null ? new Problem(null, null) : problem;
        } catch (JacksonException notOne) {
            return new Problem(null, null);
        }
    }

    private <T> T ask(Supplier<T> call) {
        try {
            var answer = call.get();
            outages.answered();
            if (answer == null) {
                throw Failures.bug("post-service answered without a body");
            }
            return answer;
        } catch (HttpClientErrorException e) {
            outages.answered();
            throw e;
        } catch (RestClientException e) {
            outages.failed(e);
            throw new Away("post-service");
        }
    }
}
