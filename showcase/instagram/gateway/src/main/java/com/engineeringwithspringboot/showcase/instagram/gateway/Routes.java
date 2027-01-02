package com.engineeringwithspringboot.showcase.instagram.gateway;

import static com.engineeringwithspringboot.showcase.instagram.gateway.Access.OPEN;
import static com.engineeringwithspringboot.showcase.instagram.gateway.Access.PERSON;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.setPath;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;
import static org.springframework.http.HttpMethod.DELETE;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpMethod.PUT;
import static org.springframework.web.servlet.function.RequestPredicates.method;

import com.engineeringwithspringboot.showcase.instagram.gateway.web.Outages;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.servlet.function.RequestPredicate;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * The routes, by owner (the table is in contracts/README.md, "Who owns what"). Paths are forwarded unchanged. A route's id
 * starts with the name of the service behind it, {@code <service>:<what>}: {@code UpstreamErrors} reads it to say who
 * didn't answer, {@link OutboundHeaders} to pick the caller token. Who may use a route is part of it, so no second list of
 * paths can disagree with this one. Nothing else is routed, and another method on one of these paths is a 405 from here.
 */
@Configuration(proxyBeanMethods = false)
class Routes {

    private final GatewayProperties properties;
    private final PersonSwitcher switcher;
    private final ServiceShare share;
    private final Outages outages;
    private final List<RouterFunction<ServerResponse>> routes = new ArrayList<>();
    private final Map<String, Set<String>> methods = new TreeMap<>();          // by path: those that are routed

    Routes(GatewayProperties properties, PersonSwitcher switcher, ServiceShare share, Outages outages) {
        this.properties = properties;
        this.switcher = switcher;
        this.share = share;
        this.outages = outages;
    }

    @Bean
    RouterFunction<ServerResponse> routesByOwner() {
        add("follow-service", "people", on(GET, "/api/people", "/api/people/{personId}"));
        add("follow-service", "follow", on(PUT, "/api/people/{personId}/follow").or(on(DELETE, "/api/people/{personId}/follow")));
        add("post-service", "posts", on(GET, "/api/people/{personId}/posts", "/api/posts/{postId}"));
        add("post-service", "drafts", on(GET, "/api/drafts", "/api/drafts/{draftId}", "/api/drafts/{draftId}/upload")
                .or(on(POST, "/api/drafts", "/api/drafts/{draftId}/addresses", "/api/drafts/{draftId}/finish"))
                .or(on(PUT, "/api/drafts/{draftId}/parts/{part}")).or(on(DELETE, "/api/drafts/{draftId}")));
        add("processing-service", "steps", on(GET, "/api/drafts/{draftId}/steps"));
        add("feed-service", "feed", on(GET, "/api/feed", "/api/feed/newest"));
        add("feed-service", "copies", on(GET, "/api/posts/{postId}/copies"));
        properties.services().keySet().forEach(this::addDocs);
        methods.forEach((path, allowed) -> routes.add(RouterFunctions.route(path(path), request -> {
            throw new HttpRequestMethodNotSupportedException(request.method().name(), allowed);
        })));
        return routes.stream().reduce(RouterFunction::and).orElseThrow();
    }

    /** Exactly this method: HEAD too would reach a service as something else. */
    private RequestPredicate on(HttpMethod method, String... paths) {
        for (var path : paths) {
            methods.computeIfAbsent(path, p -> new TreeSet<>()).add(method.name());
        }
        return method(method).and(path(paths));
    }

    /** For somebody. Whose draft it is, the service compares. */
    private void add(String service, String what, RequestPredicate paths) {
        routes.add(to(service, what, PERSON, paths).build());
    }

    private void addDocs(String service) {
        routes.add(to(service, "docs", OPEN, on(GET, "/api/docs/" + service))
                .before(setPath("/v3/api-docs")).after(ServiceDocs::atTheEdge).build());
    }

    private RouterFunctions.Builder to(String service, String what, Access access, RequestPredicate paths) {
        return route(service + ":" + what).route(paths, http())
                .before(OutboundHeaders.onlyFor(access, switcher))
                .before(share.of(service))
                .before(uri(properties.services().get(service).url()))
                .after((request, response) -> {
                    outages.answered(service);
                    return response;
                });
    }
}
