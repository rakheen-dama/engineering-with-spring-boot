package com.engineeringwithspringboot.realtimeupdates.client;

import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import com.engineeringwithspringboot.realtimeupdates.messages.NewMessage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** One HTTP client and one JSON mapper for every test client. HTTP/1.1, redirects followed (episode 7). */
public final class Http {

    public static final HttpClient CLIENT = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    public static final JsonMapper JSON = JsonMapper.builder().build();

    public static Message post(URI base, String strategy, long roomId, String author, String body) {
        var request = HttpRequest.newBuilder(base.resolve("/rooms/%d/messages?strategy=%s".formatted(roomId, strategy)))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(new NewMessage(author, body))))
                .build();
        var response = send(request);
        if (response.statusCode() != 201) {
            throw new IllegalStateException("POST answered " + response.statusCode() + ": " + response.body());
        }
        return JSON.readValue(response.body(), Message.class);
    }

    public static List<Message> messages(String json) {
        return JSON.readValue(json, new TypeReference<List<Message>>() {});
    }

    public static String get(URI uri) {
        var response = send(HttpRequest.newBuilder(uri).GET().build());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("GET " + uri + " answered " + response.statusCode() + ": " + response.body());
        }
        return response.body();
    }

    static HttpResponse<String> send(HttpRequest request) {
        try {
            return CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private Http() {
    }
}
