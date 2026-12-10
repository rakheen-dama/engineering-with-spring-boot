package com.engineeringwithspringboot.apidesign.access;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.apidesign.ApiDesignTest;
import com.engineeringwithspringboot.apidesign.security.PublicEndpoints;
import com.engineeringwithspringboot.apidesign.support.Api;
import java.util.List;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Episode 8: secure by default. Every endpoint the app maps, including ones added after the security config was
 * written (the test-only {@code /test/boom} is one), answers 401 without credentials, unless
 * {@link PublicEndpoints} names it. The sweep reads the routes from Spring MVC itself, so nobody has to remember
 * to add a new endpoint here.
 */
@ApiDesignTest
class DenyByDefaultTest {

    @Autowired Api api;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings;

    @Test
    void onlyThePublicListAnswersWithoutCredentials() {
        var open = new TreeSet<String>();
        var closed = new TreeSet<String>();
        mappings.getHandlerMethods().keySet().forEach(info -> {
            var methods = info.getMethodsCondition().getMethods().isEmpty() ? List.of("GET")
                    : info.getMethodsCondition().getMethods().stream().map(Enum::name).toList();
            for (var pattern : info.getPathPatternsCondition().getPatternValues()) {
                for (var method : methods) {
                    var path = pattern.replaceAll("\\{[^}]+}", "1");
                    var body = method.equals("GET") || method.equals("DELETE") ? null : "{}";
                    var reply = api.send(method, path, body, java.time.Duration.ofSeconds(10));
                    (reply.status() == 401 ? closed : open).add(method + " " + pattern);
                }
            }
        });
        var declared = new TreeSet<String>();
        PublicEndpoints.ALL.stream().filter(e -> !e.pattern().equals("/graphql"))
                .forEach(e -> declared.add(e.method().name() + " " + e.pattern()));

        assertThat(closed).as("endpoints that need credentials").contains("GET /test/boom", "GET /bookings/{id}");
        assertThat(open).as("endpoints that answer without credentials").isEqualTo(declared);
    }

    @Test
    void graphqlIsOpenButItsPrivateFieldsAreNot() {
        var reply = api.post("/graphql", Api.JSON.writeValueAsString(java.util.Map.of("query",
                "{ events(first: 1) { name } booking(id: 1) { id user } }")));

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.json().get("data").get("events").size()).isEqualTo(1);
        assertThat(reply.json().get("data").get("booking").isNull()).as(reply.text()).isTrue();
    }

}
