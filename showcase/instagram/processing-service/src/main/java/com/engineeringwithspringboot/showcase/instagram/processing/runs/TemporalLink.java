package com.engineeringwithspringboot.showcase.instagram.processing.runs;

import com.engineeringwithspringboot.showcase.instagram.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.instagram.processing.support.OutageLog;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.temporal.api.workflowservice.v1.DescribeNamespaceRequest;
import io.temporal.client.WorkflowServiceException;
import io.temporal.serviceclient.RpcRetryOptions;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.slf4j.LoggerFactory;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Temporal for requests: one try, 3 s. (The workers have a connection of their own that is patient.) Also the readiness check:
 * without Temporal nothing can be processed, and without anything else it can wait.
 *
 * <p><b>An outage is in the log whoever notices it:</b> a request, a probe, or the look every 5 s, for when there is neither.
 */
@Component("temporalHealthIndicator")
class TemporalLink implements HealthIndicator, AutoCloseable {

    static final Duration LIMIT = Duration.ofSeconds(3);

    private final OutageLog outages = new OutageLog(LoggerFactory.getLogger(TemporalLink.class), "Temporal");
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
                .setConnectionBackoffResetFrequency(Duration.ofSeconds(1));       // else up to two minutes after an outage
    }

    WorkflowServiceStubs service() {
        return service;
    }

    /** What a request asks of it. "There is no such run" is an answer. */
    <T> T ask(Supplier<T> call) {
        try {
            var answer = call.get();
            outages.answered();
            return answer;
        } catch (StatusRuntimeException | WorkflowServiceException e) {
            if (Status.fromThrowable(e).getCode() == Status.Code.NOT_FOUND) {
                outages.answered();
            } else {
                outages.failed(e);
            }
            throw e;
        }
    }

    @Scheduled(initialDelay = 5, fixedDelay = 5, timeUnit = TimeUnit.SECONDS)
    void look() {
        health();
    }

    @Override
    public Health health() {
        try {
            service.blockingStub().withDeadlineAfter(2, TimeUnit.SECONDS)
                    .describeNamespace(DescribeNamespaceRequest.newBuilder().setNamespace(namespace).build());
            outages.answered();
            return Health.up().build();
        } catch (StatusRuntimeException e) {
            outages.failed(e);
            return Health.down().build();
        }
    }

    @Override
    public void close() {
        service.shutdownNow();
    }
}
