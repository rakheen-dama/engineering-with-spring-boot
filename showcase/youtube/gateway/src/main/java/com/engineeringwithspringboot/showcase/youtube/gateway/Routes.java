package com.engineeringwithspringboot.showcase.youtube.gateway;

import static com.engineeringwithspringboot.showcase.youtube.gateway.Access.OPEN;
import static com.engineeringwithspringboot.showcase.youtube.gateway.Access.PERSON;
import static com.engineeringwithspringboot.showcase.youtube.gateway.Access.SWITCHER_ON;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.setPath;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;
import static org.springframework.web.servlet.function.RequestPredicates.GET;

import com.engineeringwithspringboot.showcase.youtube.gateway.web.Outages;
import java.util.ArrayList;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.function.RequestPredicate;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * The routes, by owner (the table is in contracts/README.md, "Who owns what"). Paths are forwarded unchanged. A route's id
 * starts with the name of the service behind it, {@code <service>:<what>}: {@code UpstreamErrors} reads it to say who
 * didn't answer, {@link OutboundHeaders} to pick the caller token. Who may use a route is part of it, so no second list of
 * paths can disagree with this one. Nothing else is routed: {@code /internal/**} and {@code /storage-events} stay inside.
 */
@Configuration(proxyBeanMethods = false)
class Routes {

    private final GatewayProperties properties;
    private final PeopleSwitcher switcher;
    private final ServiceShare share;
    private final Outages outages;
    private final List<RouterFunction<ServerResponse>> routes = new ArrayList<>();

    Routes(GatewayProperties properties, PeopleSwitcher switcher, ServiceShare share, Outages outages) {
        this.properties = properties;
        this.switcher = switcher;
        this.share = share;
        this.outages = outages;
    }

    @Bean
    RouterFunction<ServerResponse> routesByOwner() {
        add("video-service", "switcher", SWITCHER_ON, GET("/api/people"));
        add("processing-service", "steps", PERSON, GET("/api/clips/{id}/steps"));
        add("video-service", "clips", PERSON, path("/api/shelf", "/api/benches/{bench}/clips", "/api/bench/clips",
                "/api/clips/{id}", "/api/clips/{id}/watch", "/api/clips/{id}/viewings", "/api/clips/{id}/position",
                "/api/positions"));
        add("video-service", "uploads", PERSON, path("/api/uploads", "/api/uploads/{id}", "/api/uploads/{id}/addresses",
                "/api/uploads/{id}/parts/{part}", "/api/uploads/{id}/finish"));

        properties.services().keySet().forEach(this::addDocs);
        return routes.stream().reduce(RouterFunction::and).orElseThrow();
    }

    private void add(String service, String what, Access access, RequestPredicate paths) {
        routes.add(to(service, what, access, paths).build());
    }

    private void addDocs(String service) {
        routes.add(to(service, "docs", OPEN, GET("/api/docs/" + service))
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
