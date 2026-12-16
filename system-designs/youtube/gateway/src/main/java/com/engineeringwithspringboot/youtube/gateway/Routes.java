package com.engineeringwithspringboot.youtube.gateway;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * Three routes, all to video-service: the API, viewers' playback positions (episode 9) and the demo page. Not routed: video-service's {@code /internal/**}
 * (processing-service calls it directly), processing-service (storage calls it) and the actuators. The upload bytes
 * and the video segments never come through here: they go straight to storage and come from the edge. Timeouts:
 * {@code spring.http.clients.*} in gateway.yaml.
 */
@Configuration
class Routes {

    @Bean
    RouterFunction<ServerResponse> apiRoutes(GatewayProperties properties) {
        var video = properties.services().video();
        return route("videos")
                .route(path("/videos", "/videos/**"), http())
                .before(uri(video))
                .build()
            .and(route("progress")
                .route(path("/me/progress/**"), http())
                .before(uri(video))
                .build())
            .and(route("demo")
                .route(path("/", "/demo/**"), http())
                .before(uri(video))
                .build());
    }
}
