package com.engineeringwithspringboot.apidesign.versioning;

import java.net.URI;
import java.time.ZonedDateTime;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.accept.StandardApiVersionDeprecationHandler;
import org.springframework.web.servlet.config.annotation.ApiVersionConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Episode 7, Spring Framework 7's API versioning. A client names the version it was written for in an
 * {@code API-Version} header; one without it gets version 1, the shape every old client expects. Handlers
 * declare the versions they serve ({@code @GetMapping(version = "2")}); a handler without one serves all.
 * Version 1 replies carry {@code Deprecation} (RFC 9745) and {@code Sunset} (RFC 8594) headers.
 * <p>
 * The same configuration can read the version from the path ({@code /v2/tickets/1}, {@code usePathSegment}),
 * a query parameter or a media type parameter instead.
 */
@Configuration
class Versioning implements WebMvcConfigurer {

    static final ZonedDateTime V1_DEPRECATED = ZonedDateTime.parse("2026-12-01T00:00:00Z");
    static final ZonedDateTime V1_SUNSET = ZonedDateTime.parse("2027-06-01T00:00:00Z");

    @Override
    public void configureApiVersioning(ApiVersionConfigurer api) {
        var deprecation = new StandardApiVersionDeprecationHandler();
        deprecation.configureVersion("1")
                // Every request without a version resolves to 1, on every endpoint: only tickets have a v2.
                .setRequestPredicate(request -> request.getRequestURI().startsWith("/tickets/"))
                .setDeprecationDate(V1_DEPRECATED)
                .setSunsetDate(V1_SUNSET)
                .setSunsetLink(URI.create("https://api.ewsb.test/changes/ticket-price-v2"));
        api.useRequestHeader("API-Version")
                .setDefaultVersion("1")
                .setVersionRequired(false)
                .setDeprecationHandler(deprecation);
    }
}
