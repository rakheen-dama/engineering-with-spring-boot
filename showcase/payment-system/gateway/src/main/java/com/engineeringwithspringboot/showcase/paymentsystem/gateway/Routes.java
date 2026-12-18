package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import static com.engineeringwithspringboot.showcase.paymentsystem.gateway.OnBehalfOf.MERCHANT_API;
import static com.engineeringwithspringboot.showcase.paymentsystem.gateway.OnBehalfOf.MERCHANT_STAFF;
import static com.engineeringwithspringboot.showcase.paymentsystem.gateway.OnBehalfOf.NOBODY;
import static com.engineeringwithspringboot.showcase.paymentsystem.gateway.OnBehalfOf.OPERATOR_STAFF;
import static com.engineeringwithspringboot.showcase.paymentsystem.gateway.OnBehalfOf.OUTSIDE_WORLD;
import static com.engineeringwithspringboot.showcase.paymentsystem.gateway.OnBehalfOf.STAFF;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.prefixPath;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.setPath;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.stripPrefix;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * The routes, by owner (the table is in contracts/README.md, "Who owns what"); a service without an address has none.
 * A route's id starts with the name of the service behind it, {@code <service>:<what>}: {@code UpstreamErrors} reads it
 * to say who didn't answer, {@link OutboundHeaders} to pick the caller token. Nothing else is routed, so every service's
 * {@code /internal/**} and the card network's own paths stay off the edge.
 */
@Configuration(proxyBeanMethods = false)
class Routes {

    private static final Function<ServerRequest, ServerRequest> AS_IT_IS = request -> request;

    private final GatewayProperties properties;
    private final List<RouterFunction<ServerResponse>> routes = new ArrayList<>();

    Routes(GatewayProperties properties) {
        this.properties = properties;
    }

    @Bean
    RouterFunction<ServerResponse> routesByOwner() {
        merchantApi();
        dashboard();
        operator();
        outsideWorld();
        properties.services().keySet().forEach(service ->
                add(service, "docs", NOBODY, setPath("/v3/api-docs"), "/api/docs/" + service));
        return routes.stream().reduce(RouterFunction::and).orElseThrow();
    }

    private void merchantApi() {
        add("payment-service", "api", MERCHANT_API, AS_IT_IS, "/v1/payment-intents", "/v1/payment-intents/{id}",
                "/v1/payment-intents/{id}/transactions", "/v1/payment-intents/{id}/cancel");
        add("reconciliation-service", "api", MERCHANT_API, AS_IT_IS, "/v1/payment-intents/{id}/history", "/v1/balance");
        add("webhook-service", "api", MERCHANT_API, AS_IT_IS, "/v1/webhook-endpoints", "/v1/webhook-endpoints/{id}");
        add("card-vault", "tokens", MERCHANT_API, AS_IT_IS, "/v1/tokens");
        add("card-vault", "card-fields", NOBODY, AS_IT_IS, "/v1/elements/card.html", "/v1/elements/card.js",
                "/v1/elements/card.css", "/v1/elements/key");
    }

    private void dashboard() {
        var asDashboard = under("/dashboard", 1);
        add("payment-service", "dashboard", MERCHANT_STAFF, asDashboard, "/api/payments", "/api/payments/{id}",
                "/api/payments/{id}/cancel", "/api/developers");
        add("payment-service", "change-stream", STAFF, asDashboard, "/api/change-stream");
        add("reconciliation-service", "dashboard", MERCHANT_STAFF, asDashboard, "/api/payments/{id}/history",
                "/api/balance");
        add("webhook-service", "dashboard", MERCHANT_STAFF, asDashboard, "/api/payments/{id}/webhooks",
                "/api/webhook-endpoints/**", "/api/webhook-deliveries/**");
    }

    private void operator() {
        add("payment-service", "operator", OPERATOR_STAFF, stripPrefix(1), "/api/operator/merchants");
        add("reconciliation-service", "operator", OPERATOR_STAFF, stripPrefix(1), "/api/operator/inquiries",
                "/api/operator/settlement-runs", "/api/operator/discrepancies/**", "/api/operator/ledger/**");
    }

    private void outsideWorld() {
        add("card-network", "demo", OUTSIDE_WORLD, under("/demo", 3), "/api/demo/network/**");
        add("demo-shop", "demo", OUTSIDE_WORLD, under("/demo", 3), "/api/demo/shop/**");
    }

    /** {@code prefix} in place of the path's first {@code segments}. */
    private static Function<ServerRequest, ServerRequest> under(String prefix, int segments) {
        return stripPrefix(segments).andThen(prefixPath(prefix));
    }

    private void add(String service, String what, OnBehalfOf whose, Function<ServerRequest, ServerRequest> rewrite,
                     String... paths) {
        var target = properties.present().get(service);
        if (target != null) {
            routes.add(route(service + ":" + what).route(path(paths), http())
                    .before(OutboundHeaders.onBehalfOf(whose)).before(rewrite).before(uri(target.uri())).build());
        }
    }
}
