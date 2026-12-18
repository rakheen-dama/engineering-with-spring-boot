package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** The paths come from the running gateway, so a new route is in here without anyone thinking of it. */
class EveryChangeNeedsTheCsrfTokenTest extends EdgeTest {

    private static final Pattern PATH = Pattern.compile("/api/[\\w/{}*.-]*");

    @Autowired
    List<RouterFunction<?>> routes;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping controllers;

    @Test
    void nothingIsForwardedWithoutIt() {
        var demo = Browser.signedIn(port, "demo");
        var operator = Browser.signedIn(port, "operator");

        for (var path : paths()) {
            var who = path.startsWith("/api/operator") || path.startsWith("/api/demo") ? operator : demo;
            for (var method : List.of("POST", "PUT", "DELETE", "PATCH")) {
                var concrete = path.replace("{id}", "x").replace("**", "x");
                var answer = who.send(who.request(method, concrete, "{}"));      // with its cookies, without the header
                assertThat(answer.statusCode() + " " + answer.body()).as(method + " " + path)
                        .startsWith("403").contains("\"code\":\"csrf\"");
            }
        }
        assertThat(SERVICES.received).isEmpty();
        assertThat(operator.get("/api/session").statusCode()).as("still signed in").isEqualTo(200);
    }

    private TreeSet<String> paths() {
        var paths = new TreeSet<String>();
        routes.forEach(route -> PATH.matcher(route.toString()).results().forEach(found -> paths.add(found.group())));
        controllers.getHandlerMethods().keySet().forEach(mapping -> mapping.getPatternValues().stream()
                .filter(path -> path.startsWith("/api/")).forEach(paths::add));
        assertThat(paths).as("read from the routes and the controllers").contains("/api/payments/{id}/cancel",
                "/api/webhook-endpoints/**", "/api/operator/settlement-runs", "/api/demo/network/**", "/api/session");
        return paths;
    }
}
