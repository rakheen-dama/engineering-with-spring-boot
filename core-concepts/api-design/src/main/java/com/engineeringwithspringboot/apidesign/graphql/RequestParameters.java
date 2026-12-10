package com.engineeringwithspringboot.apidesign.graphql;

import java.util.HashMap;
import org.springframework.graphql.server.WebGraphQlInterceptor;
import org.springframework.graphql.server.WebGraphQlRequest;
import org.springframework.graphql.server.WebGraphQlResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

/**
 * GraphQL has one endpoint, so the episode's strategy travels as a query parameter on it, as for REST
 * ({@code POST /graphql?strategy=graphql-batched}). This copies {@code strategy} and {@code access} into the
 * GraphQL context, where resolvers read them with {@code @ContextValue}.
 */
@Component
class RequestParameters implements WebGraphQlInterceptor {

    @Override
    public Mono<WebGraphQlResponse> intercept(WebGraphQlRequest request, Chain chain) {
        var query = UriComponentsBuilder.fromUri(request.getUri().toUri()).build().getQueryParams();
        var context = new HashMap<String, Object>();
        context.put("strategy", query.getFirst("strategy") == null ? "graphql-batched" : query.getFirst("strategy"));
        if (query.getFirst("access") != null) context.put("access", query.getFirst("access"));
        request.configureExecutionInput((input, builder) -> builder.graphQLContext(context).build());
        return chain.next(request);
    }
}
