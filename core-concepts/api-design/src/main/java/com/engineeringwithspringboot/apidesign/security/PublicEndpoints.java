package com.engineeringwithspringboot.apidesign.security;

import java.util.List;
import org.springframework.http.HttpMethod;

/**
 * The only endpoints anyone may call without credentials. Everything else needs a token or an API key, including
 * endpoints added later that nobody remembered to protect: authentication is opt-out, not opt-in.
 * Episode 8's sweep calls every mapped endpoint without credentials and checks this list is the whole truth.
 */
public final class PublicEndpoints {

    public record Endpoint(HttpMethod method, String pattern) {
    }

    public static final List<Endpoint> ALL = List.of(
            new Endpoint(HttpMethod.GET, "/events"),
            new Endpoint(HttpMethod.GET, "/events/{id}"),
            new Endpoint(HttpMethod.GET, "/venues/{id}"),
            new Endpoint(HttpMethod.GET, "/tickets/{id}"),
            // GraphQL has one endpoint: public queries (events) are open, resolvers check the caller for the rest.
            new Endpoint(HttpMethod.POST, "/graphql"));

    private PublicEndpoints() {
    }
}
