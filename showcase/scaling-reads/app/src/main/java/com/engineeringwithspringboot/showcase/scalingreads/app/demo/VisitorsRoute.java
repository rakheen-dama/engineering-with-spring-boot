package com.engineeringwithspringboot.showcase.scalingreads.app.demo;

import com.engineeringwithspringboot.showcase.scalingreads.app.ThistlewickProperties;
import io.swagger.v3.oas.annotations.Hidden;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * The way from the UI to the demo visitors, a separate service outside the product. It exists only where
 * {@code DEMO_VISITORS_URL} is set (local runs); without it these paths are a 404. Two fixed paths, passed through as
 * they are: the visitors then read and review through the public API like anybody else.
 */
@Hidden
@RestController
@RequestMapping("/api/demo-visitors/runs")
@ConditionalOnExpression("!'${thistlewick.visitors-url:}'.isBlank()")
class VisitorsRoute {

    private final RestClient visitors;

    VisitorsRoute(RestClient.Builder builder, ThistlewickProperties properties) {
        this.visitors = builder.baseUrl(properties.visitorsUrl().strip()).build();
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Object> start(@RequestBody byte[] run) {
        return pass(visitors.post().uri("/runs").contentType(MediaType.APPLICATION_JSON).body(run));
    }

    @GetMapping("/{id}")
    ResponseEntity<Object> run(@PathVariable UUID id) {
        return pass(visitors.get().uri("/runs/{id}", id));
    }

    private static ResponseEntity<Object> pass(RestClient.RequestHeadersSpec<?> request) {
        try {
            return request.exchange((sent, answer) -> ResponseEntity.status(answer.getStatusCode())
                    .contentType(answer.getHeaders().getContentType() == null ? MediaType.APPLICATION_JSON
                            : answer.getHeaders().getContentType())
                    .body(answer.getBody().readAllBytes()));
        } catch (ResourceAccessException e) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, "the demo visitors are unavailable"));
        }
    }
}
