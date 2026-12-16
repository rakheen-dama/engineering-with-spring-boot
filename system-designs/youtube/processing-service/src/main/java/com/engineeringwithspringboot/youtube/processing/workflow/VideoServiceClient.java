package com.engineeringwithspringboot.youtube.processing.workflow;

import com.engineeringwithspringboot.youtube.processing.ProcessingProperties;
import com.engineeringwithspringboot.youtube.processing.workflow.Model.MediaDoc;
import java.net.http.HttpClient;
import java.util.Map;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * video-service's internal API. Each call has a connect and a read timeout; it isn't retried here: it runs inside an
 * activity, and Temporal retries the activity (bounded, with backoff). Both calls are idempotent.
 */
@Component
class VideoServiceClient {

    private final RestClient http;

    VideoServiceClient(RestClient.Builder builder, ProcessingProperties properties) {
        var settings = properties.videoService();
        var factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(settings.connectTimeout()).build());
        factory.setReadTimeout(settings.readTimeout());
        this.http = builder.baseUrl(settings.url().toString()).requestFactory(factory)
                .defaultHeader("Authorization", "Bearer " + settings.token())
                .build();
    }

    void status(String videoId, String status) {
        http.put().uri("/internal/videos/{id}/status", videoId).body(Map.of("status", status))
                .retrieve().toBodilessEntity();
    }

    void publish(String videoId, MediaDoc media) {
        http.put().uri("/internal/videos/{id}/media", videoId).body(media).retrieve().toBodilessEntity();
    }
}
