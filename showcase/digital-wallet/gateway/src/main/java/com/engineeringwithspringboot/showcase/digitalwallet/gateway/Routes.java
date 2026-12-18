package com.engineeringwithspringboot.showcase.digitalwallet.gateway;

import static com.engineeringwithspringboot.showcase.digitalwallet.gateway.Access.OPEN;
import static com.engineeringwithspringboot.showcase.digitalwallet.gateway.Access.OPERATOR;
import static com.engineeringwithspringboot.showcase.digitalwallet.gateway.Access.PERSON;
import static com.engineeringwithspringboot.showcase.digitalwallet.gateway.Access.SWITCHER_ON;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.setPath;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;
import static org.springframework.web.servlet.function.RequestPredicates.GET;
import static org.springframework.web.servlet.function.RequestPredicates.POST;

import java.util.ArrayList;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.function.RequestPredicate;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * The routes, by owner (the table is in contracts/README.md, "Who owns what"); a service without an address has none.
 * Paths are forwarded unchanged. A route's id starts with the name of the service behind it, {@code <service>:<what>}:
 * {@code UpstreamErrors} reads it to say who didn't answer, {@link OutboundHeaders} to pick the caller token. Who may use
 * a route is part of it, so no second list of paths can disagree with this one. Nothing else is routed: the wallet's
 * {@code /internal/**} and the payment network's {@code /v1/**} stay off the edge.
 */
@Configuration(proxyBeanMethods = false)
class Routes {

    private final GatewayProperties properties;
    private final AccountSwitcher switcher;
    private final ServiceShare share;
    private final List<RouterFunction<ServerResponse>> routes = new ArrayList<>();

    Routes(GatewayProperties properties, AccountSwitcher switcher, ServiceShare share) {
        this.properties = properties;
        this.switcher = switcher;
        this.share = share;
    }

    @Bean
    RouterFunction<ServerResponse> routesByOwner() {
        add("wallet-service", "switcher", SWITCHER_ON, GET("/api/switcher/people").or(POST("/api/people")));
        add("wallet-service", "wallet", PERSON, path("/api/people/{handle}", "/api/wallet", "/api/transfers",
                "/api/movements", "/api/movements/{id}", "/api/outbox"));
        add("wallet-service", "books", OPERATOR, path("/api/books/ledger"));

        add("funding-service", "money-in-and-out", PERSON, path("/api/payment-methods", "/api/top-ups",
                "/api/top-ups/{id}", "/api/cash-outs", "/api/cash-outs/{id}"));
        add("funding-service", "books", OPERATOR, path("/api/books/network"));
        add("funding-service", "network-events", OPEN, POST("/webhooks/payments"));

        add("notification-service", "notifications", PERSON, path("/api/notifications", "/api/notifications/read"));

        add("outside-world", "demo", SWITCHER_ON, path("/api/demo/**"));

        properties.present().keySet().forEach(this::addDocs);
        return routes.stream().reduce(RouterFunction::and).orElseThrow();
    }

    private void add(String service, String what, Access access, RequestPredicate paths) {
        if (properties.present().containsKey(service)) {
            routes.add(to(service, what, access, paths).build());
        }
    }

    private void addDocs(String service) {
        routes.add(to(service, "docs", OPEN, GET("/api/docs/" + service))
                .before(setPath("/v3/api-docs")).after(ServiceDocs::atTheEdge).build());
    }

    private RouterFunctions.Builder to(String service, String what, Access access, RequestPredicate paths) {
        return route(service + ":" + what).route(paths, http())
                .before(OutboundHeaders.onlyFor(access, switcher))
                .before(share.of(service))
                .before(uri(properties.services().get(service).uri()));
    }
}
