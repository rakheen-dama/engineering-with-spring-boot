package com.engineeringwithspringboot.newsfeed.systemtests.support;


import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The system as its users see it: through the gateway, as somebody. */
public final class Api {

    public record Response(int status, JsonNode body) {

        public JsonNode ok() {
            if (status / 100 != 2) {
                throw new AssertionError("answered " + status + ": " + body);
            }
            return body;
        }
    }

    public record Item(String postId, String authorId, String content) {
    }

    public record Page(List<Item> items, String next, boolean partial) {

        public List<String> texts() {
            return items.stream().map(Item::content).toList();
        }
    }

    private final RestClient http;

    public Api(URI service) {
        // Every call of the tests has a timeout too: a service that stops answering fails the test.
        var requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        requests.setReadTimeout(Duration.ofSeconds(30));
        this.http = RestClient.builder().baseUrl(service.toString()).requestFactory(requests)
                .bufferContent((uri, method) -> true).build();          // with a Content-Length: the gateway wants one
    }

    public Response call(HttpMethod method, String as, String path, Object body) {
        var request = http.method(method).uri(path).header("X-User-Id", as);
        if (body != null) {
            request.body(body);
        }
        return request.exchange((q, response) -> {
            var bytes = response.getBody().readAllBytes();
            return new Response(response.getStatusCode().value(),
                    bytes.length == 0 ? null : JsonMapper.shared().readTree(bytes));
        });
    }

    public Response tryPost(String author, String content) {
        return call(HttpMethod.POST, author, "/posts", Map.of("content", content));
    }

    /** The new post's id. */
    public String post(String author, String content) {
        return tryPost(author, content).ok().get("postId").asString();
    }

    public void edit(String author, String postId, String content) {
        call(HttpMethod.PUT, author, "/posts/" + postId, Map.of("content", content)).ok();
    }

    public void follow(String follower, String followee) {
        call(HttpMethod.PUT, follower, "/users/" + followee + "/follow", null).ok();
    }

    public Page feed(String user, int size, String cursor) {
        var body = call(HttpMethod.GET, user, "/feed?pageSize=" + size + (cursor == null ? "" : "&cursor=" + cursor),
                null).ok();
        return new Page(body.get("items").valueStream().map(i -> new Item(i.get("postId").asString(),
                i.get("authorId").asString(), i.get("content").asString())).toList(),
                body.get("nextCursor").isNull() ? null : body.get("nextCursor").asString(),
                body.get("partial").asBoolean());
    }

    /** The texts of the first page of 20. */
    public List<String> feed(String user) {
        return feed(user, 20, null).texts();
    }

    /** The texts of the whole feed, page by page. */
    public List<String> scroll(String user, int size) {
        var all = new ArrayList<String>();
        String cursor = null;
        do {
            var page = feed(user, size, cursor);
            all.addAll(page.texts());
            cursor = page.next();
        } while (cursor != null);
        return all;
    }
}
