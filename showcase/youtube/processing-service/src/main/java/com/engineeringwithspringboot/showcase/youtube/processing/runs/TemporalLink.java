package com.engineeringwithspringboot.showcase.youtube.processing.runs;

import com.engineeringwithspringboot.showcase.youtube.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Link;
import io.grpc.StatusRuntimeException;
import io.temporal.api.workflowservice.v1.DescribeNamespaceRequest;
import io.temporal.serviceclient.RpcRetryOptions;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Temporal for requests: one try, 3 s. (The workers have a connection of their own that is patient.) Also the readiness check:
 * without Temporal nothing can be processed, and without anything else it can wait.
 */
@Component("temporal")
class TemporalLink implements HealthIndicator, AutoCloseable {

    static final Duration LIMIT = Duration.ofSeconds(3);

    private final Link link = new Link("Temporal");
    private final WorkflowServiceStubs service;
    private final String namespace;

    TemporalLink(ProcessingProperties properties) {
        this.namespace = properties.temporal().namespace();
        this.service = WorkflowServiceStubs.newServiceStubs(options(properties)
                .setRpcTimeout(LIMIT).setRpcQueryTimeout(LIMIT)
                .setRpcRetryOptions(RpcRetryOptions.newBuilder().setMaximumAttempts(1).build())
                .build());
    }

    static WorkflowServiceStubsOptions.Builder options(ProcessingProperties properties) {
        return WorkflowServiceStubsOptions.newBuilder().setTarget(properties.temporal().address())
                .setConnectionBackoffResetFrequency(Duration.ofSeconds(2));       // else up to two minutes after an outage
    }

    WorkflowServiceStubs service() {
        return service;
    }

    @Override
    public Health health() {
        try {
            service.blockingStub().withDeadlineAfter(2, TimeUnit.SECONDS)
                    .describeNamespace(DescribeNamespaceRequest.newBuilder().setNamespace(namespace).build());
            link.answered();
            return Health.up().build();
        } catch (StatusRuntimeException e) {
            link.failed(e.getStatus().getCode().name());
            return Health.down().build();
        }
    }

    @Override
    public void close() {
        service.shutdownNow();
    }
}
