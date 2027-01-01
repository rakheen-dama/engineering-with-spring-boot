package com.engineeringwithspringboot.showcase.topk.gateway;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.setPath;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpMethod.PUT;
import static org.springframework.web.servlet.function.RequestPredicates.method;

import com.engineeringwithspringboot.showcase.topk.gateway.support.Route;
import com.engineeringwithspringboot.showcase.topk.gateway.web.Outages;
import com.engineeringwithspringboot.showcase.topk.gateway.web.UpstreamErrors;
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
import org.springframework.web.servlet.function.ServerResponse;

/**
 * The routes, by owner (contracts/README.md, "Who owns what"). Paths are forwarded unchanged. A route's id starts with the
 * name of the service behind it ({@code support.Route}). What is switched off isn't routed, so it is a 404 like anything
 * nobody owns. Another method on one of these paths is a 405 from here.
 */
@Configuration(proxyBeanMethods = false)
class Routes {

    static final String INGEST = "loan-ingest";
    static final String TITLES = "top-titles";
    /** The one route that a desk's pass goes through. */
    static final String HANDING_IN = INGEST + ":loans";

    private final GatewayProperties properties;
    private final Places places;
    private final Outages outages;
    private final List<RouterFunction<ServerResponse>> routes = new ArrayList<>();
    private final Map<String, Set<String>> methods = new TreeMap<>();          // by path: those that are routed

    Routes(GatewayProperties properties, Places places, Outages outages) {
        this.properties = properties;
        this.places = places;
        this.outages = outages;
    }

    @Bean
    RouterFunction<ServerResponse> routesByOwner() {
        add(INGEST, "loans", on(POST, Route.LOANS));
        add(TITLES, "board", on(GET, "/v1/board/{window}"));
        add(TITLES, "title", on(GET, "/v1/titles/{titleId}"));
        add(TITLES, "sheets", on(GET, "/v1/sheets", "/v1/sheets/{kind}/{id}", "/v1/sheets/{kind}/{id}/csv"));
        if (properties.countingRoom()) {
            add(TITLES, "counting", on(GET, "/api/counting"));
        }
        if (properties.demo()) {
            add(GatewayProperties.DESKS, "demo", on(GET, "/api/demo/desks")
                    .or(on(PUT, "/api/demo/lending", "/api/demo/van", "/api/demo/line"))
                    .or(on(POST, "/api/demo/lost-answers", "/api/demo/comparison")));
        }
        var edge = new ServiceDocs(Set.copyOf(methods.keySet()));
        properties.services().keySet().forEach(service -> addDocs(service, edge));
        methods.forEach((path, allowed) -> routes.add(RouterFunctions.route(path(path), request -> {
            throw new HttpRequestMethodNotSupportedException(request.method().name(), allowed);
        })));
        return routes.stream().reduce(RouterFunction::and).orElseThrow();
    }

    /** Exactly this method: HEAD isn't in the contract. */
    private RequestPredicate on(HttpMethod method, String... paths) {
        for (var path : paths) {
            methods.computeIfAbsent(path, p -> new TreeSet<>()).add(method.name());
        }
        return method(method).and(path(paths));
    }

    private void add(String service, String what, RequestPredicate paths) {
        routes.add(to(service, what, paths).build());
    }

    private void addDocs(String service, ServiceDocs edge) {
        routes.add(to(service, "docs", on(GET, "/api/docs/" + service))
                .before(setPath("/v3/api-docs")).after(edge::rewrite).build());
    }

    private RouterFunctions.Builder to(String service, String what, RequestPredicate paths) {
        return route(service + ":" + what).route(paths, http())
                .before(places.takeOne(service))
                .before(uri(properties.services().get(service).url()))
                .after((request, response) -> {
                    OurToken.check(request, response);
                    outages.answered(service, UpstreamErrors.asked(request.servletRequest()));
                    return response;
                });
    }
}
