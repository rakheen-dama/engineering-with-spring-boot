package com.engineeringwithspringboot.showcase.paymentsystem.shop.support;

import java.net.URI;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Calls the shop, and takes every status for an answer. */
public record Http(int port) {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public record Answer(int status, String raw, HttpHeaders headers) {

        public JsonNode body() {
            return JSON.readTree(raw);
        }

        public String text(String field) {
            return body().required(field).asStringOpt().orElse(null);
        }
    }

    public Answer send(HttpMethod method, String path, String body, String... headers) {
        var request = RestClient.create().method(method).uri(URI.create("http://127.0.0.1:" + port + path));
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).body(body);
        }
        var response = request.retrieve().onStatus(s -> true, (r, a) -> { }).toEntity(String.class);
        return new Answer(response.getStatusCode().value(), response.getBody(), response.getHeaders());
    }
}
