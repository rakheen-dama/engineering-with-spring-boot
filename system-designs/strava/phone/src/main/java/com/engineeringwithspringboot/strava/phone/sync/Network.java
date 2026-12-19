package com.engineeringwithspringboot.strava.phone.sync;

import com.engineeringwithspringboot.strava.phone.PhoneProperties;
import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

/** Every phone's connection to the gateway: on or off per athlete, with a timeout on every request. */
@Component
public class Network {

    public record Reply(int status, JsonNode body) {
    }

    private final RestClient sync;
    private final RestClient live;
    private final List<ReplyHook> hooks;
    private final Map<String, Boolean> offline = new ConcurrentHashMap<>();
    private final Map<String, LongAdder> sent = new ConcurrentHashMap<>();

    Network(RestClient.Builder http, PhoneProperties properties, ObjectProvider<ReplyHook> hooks) {
        this.sync = client(http, properties, Duration.ofSeconds(2), Duration.ofSeconds(10));
        this.live = client(http, properties, Duration.ofSeconds(1), Duration.ofSeconds(2));
        this.hooks = hooks.orderedStream().toList();
    }

    private static RestClient client(RestClient.Builder http, PhoneProperties properties, Duration connect,
                                     Duration read) {
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(connect).build());
        requests.setReadTimeout(read);
        // Whole bodies, not streamed ones: see ProxyClient in the gateway.
        return http.clone().baseUrl(properties.gatewayUrl().toString()).requestFactory(requests)
                .bufferContent((uri, method) -> true).build();
    }

    public void online(String athleteId, boolean online) {
        offline.put(athleteId, !online);
    }

    public boolean online(String athleteId) {
        return !offline.getOrDefault(athleteId, false);
    }

    /** Requests this athlete's phone sent, live ones included. */
    public long requests(String athleteId) {
        return sent.getOrDefault(athleteId, new LongAdder()).sum();
    }

    /** A request whose answer matters. A 2xx or a 409 is an answer; anything else is a {@link SyncException}. */
    public Reply send(String athleteId, HttpMethod method, String path, Object body) {
        return exchange(sync, athleteId, method, path, body);
    }

    /** A live update: less patience, as the next one is seconds away. */
    public void sendLive(String athleteId, String path, Object body) {
        exchange(live, athleteId, HttpMethod.POST, path, body);
    }

    private Reply exchange(RestClient client, String athleteId, HttpMethod method, String path, Object body) {
        if (!online(athleteId)) {
            throw new SyncException("offline", null);
        }
        sent.computeIfAbsent(athleteId, a -> new LongAdder()).increment();
        try {
            var reply = client.method(method).uri(path).header("X-Athlete-Id", athleteId).body(body)
                    .exchange((request, response) -> new Reply(response.getStatusCode().value(),
                            response.getHeaders().getContentLength() == 0 ? null : response.bodyTo(JsonNode.class)));
            for (var hook : hooks) {
                hook.replied(method.name(), path);
            }
            if (reply.status / 100 != 2 && reply.status != 409) {
                throw new SyncException(method + " " + path + " answered " + reply.status + ": " + reply.body, null);
            }
            return reply;
        } catch (RestClientException | IOException e) {
            throw new SyncException(method + " " + path + " got no answer", e);
        }
    }
}
