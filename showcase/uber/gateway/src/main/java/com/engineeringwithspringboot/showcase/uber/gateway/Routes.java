package com.engineeringwithspringboot.showcase.uber.gateway;

import static com.engineeringwithspringboot.showcase.uber.gateway.Access.DISPATCHER;
import static com.engineeringwithspringboot.showcase.uber.gateway.Access.OPEN;
import static com.engineeringwithspringboot.showcase.uber.gateway.Access.PERSON;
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

import com.engineeringwithspringboot.showcase.uber.gateway.web.Outages;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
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
    private final PushStreams streams;
    private final Outages outages;
    private final List<RouterFunction<ServerResponse>> routes = new ArrayList<>();
    private final Map<String, Set<String>> methods = new TreeMap<>();          // by path: those that are routed

    Routes(GatewayProperties properties, PersonSwitcher switcher, ServiceShare share, PushStreams streams, Outages outages) {
        this.properties = properties;
        this.switcher = switcher;
        this.share = share;
        this.streams = streams;
        this.outages = outages;
    }

    @Bean
    RouterFunction<ServerResponse> routesByOwner() {
        add("ride-service", "people", PERSON, on(GET, "/api/me").or(on(PUT, "/api/me")));
        add("ride-service", "rides", PERSON, on(GET, "/api/rides", "/api/rides/current", "/api/rides/{rideId}", "/api/rides/{rideId}/car")
                .or(on(POST, "/api/fares", "/api/rides", "/api/rides/{rideId}/cancel", "/api/rides/{rideId}/pickup",
                        "/api/rides/{rideId}/complete")));
        add("ride-service", "driver", PERSON, on(GET, "/api/driver").or(on(POST, "/api/driver/back"))
                .or(on(PUT, "/api/driver/offers/{offerId}")));
        add("ride-service", "dispatch", DISPATCHER, on(GET, "/api/dispatch/rides"));
        add("location-service", "positions", PERSON, on(POST, "/api/driver/position", "/api/driver/off-duty"));
        add("location-service", "dispatch", DISPATCHER, on(GET, "/api/dispatch/drivers"));
        if (properties.demo()) {
            add(GatewayProperties.CITY, "people", OPEN, on(GET, "/api/city/people"));
            routes.add(to(GatewayProperties.CITY, "push", PERSON, on(GET, "/api/driver/push"), streams.placeAt(GatewayProperties.CITY)).build());
            add(GatewayProperties.CITY, "city", DISPATCHER, on(GET, "/api/city").or(on(POST, "/api/city/drivers", "/api/city/concert"))
                    .or(on(DELETE, "/api/city/drivers")).or(on(PUT, "/api/city/partners/{partner}")));
        }
        properties.services().keySet().forEach(this::addDocs);
        methods.forEach((path, allowed) -> routes.add(RouterFunctions.route(path(path), request -> {
            throw new HttpRequestMethodNotSupportedException(request.method().name(), allowed);
        })));
        return routes.stream().reduce(RouterFunction::and).orElseThrow();
    }

    /** Exactly this method: HEAD too would reach a service as something else, a push stream for one. */
    private RequestPredicate on(HttpMethod method, String... paths) {
        for (var path : paths) {
            methods.computeIfAbsent(path, p -> new TreeSet<>()).add(method.name());
        }
        return method(method).and(path(paths));
    }

    private void add(String service, String what, Access access, RequestPredicate paths) {
        routes.add(to(service, what, access, paths, share.of(service)).build());
    }

    private void addDocs(String service) {
        routes.add(to(service, "docs", OPEN, on(GET, "/api/docs/" + service), share.of(service))
                .before(setPath("/v3/api-docs")).after(ServiceDocs::atTheEdge).build());
    }

    /** @param place takes the place that the request holds while the service works on it */
    private RouterFunctions.Builder to(String service, String what, Access access, RequestPredicate paths,
                                       Function<ServerRequest, ServerRequest> place) {
        return route(service + ":" + what).route(paths, http())
                .before(OutboundHeaders.onlyFor(access, switcher))
                .before(place)
                .before(uri(properties.services().get(service).url()))
                .after((request, response) -> {
                    outages.answered(service);
                    return response;
                });
    }
}
