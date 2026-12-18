package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.endpoints;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.support.NotFound;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The same three calls for a merchant's server (signed) and its dashboard (signed in); the gateway tells who it is. */
@RestController
@RequestMapping({"/v1/webhook-endpoints", "/dashboard/webhook-endpoints"})
class EndpointsController {

    record NewEndpoint(@NotBlank(message = "is required") @Size(max = 2048, message = "must be at most 2048 characters")
                       String url) {
    }

    record EndpointList(List<Endpoints.Endpoint> items) {
    }

    private final Endpoints endpoints;

    EndpointsController(Endpoints endpoints) {
        this.endpoints = endpoints;
    }

    @Operation(summary = "Register an endpoint; the only time its secret is shown")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Endpoints.Created register(@Parameter(hidden = true) @RequestHeader("X-Merchant-Id") String merchantId,
                               @Valid @RequestBody NewEndpoint body) {
        return endpoints.register(merchantId, body.url());
    }

    @Operation(summary = "The merchant's endpoints, newest first, without secrets")
    @GetMapping
    EndpointList list(@Parameter(hidden = true) @RequestHeader("X-Merchant-Id") String merchantId) {
        return new EndpointList(endpoints.list(merchantId));
    }

    @Operation(summary = "Stop sending to an endpoint", description = "Its pending deliveries end as failed.")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@Parameter(hidden = true) @RequestHeader("X-Merchant-Id") String merchantId, @PathVariable String id) {
        if (!id.matches("we_[0-9a-f]{24}")) {
            throw new NotFound("no such webhook endpoint");
        }
        endpoints.delete(merchantId, id);
    }
}
