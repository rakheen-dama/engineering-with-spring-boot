package com.engineeringwithspringboot.showcase.uber.matching.temporal;

import com.engineeringwithspringboot.showcase.uber.matching.MatchingProperties;
import com.engineeringwithspringboot.showcase.uber.matching.support.OutageLog;
import io.grpc.StatusRuntimeException;
import io.temporal.api.workflowservice.v1.DescribeNamespaceRequest;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowClientOptions;
import io.temporal.opentracing.OpenTracingClientInterceptor;
import io.temporal.opentracing.OpenTracingOptions;
import io.temporal.serviceclient.RpcRetryOptions;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.slf4j.LoggerFactory;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Temporal, for calls that somebody waits for: one try, 3 s. (Workers need a connection of their own that is patient: they ask
 * for work and wait.) Also the readiness check: without Temporal no search goes on.
 */
@Component("temporalHealthIndicator")
class TemporalLink implements HealthIndicator, AutoCloseable {

    static final Duration LIMIT = Duration.ofSeconds(3);

    private final OutageLog log = new OutageLog(LoggerFactory.getLogger(TemporalLink.class), "Temporal");
    private final WorkflowServiceStubs service;
    private final WorkflowClient client;
    private final String namespace;

    TemporalLink(MatchingProperties properties, OpenTracingOptions tracing) {
        this.namespace = properties.temporal().namespace();
        this.service = WorkflowServiceStubs.newServiceStubs(options(properties)
                .setRpcTimeout(LIMIT).setRpcQueryTimeout(LIMIT)
                .setRpcRetryOptions(RpcRetryOptions.newBuilder().setMaximumAttempts(1).build())
                .build());
        this.client = WorkflowClient.newInstance(service, WorkflowClientOptions.newBuilder().setNamespace(namespace)
                .setInterceptors(new OpenTracingClientInterceptor(tracing)).build());
    }

    static WorkflowServiceStubsOptions.Builder options(MatchingProperties properties) {
        return WorkflowServiceStubsOptions.newBuilder().setTarget(properties.temporal().address())
                .setConnectionBackoffResetFrequency(Duration.ofSeconds(2));       // else up to two minutes after an outage
    }

    /** For what is started and signalled from here. */
    WorkflowClient client() {
        return client;
    }

    void failed(StatusRuntimeException why) {
        log.failed(why);
    }

    @Override
    public Health health() {
        try {
            service.blockingStub().withDeadlineAfter(2, TimeUnit.SECONDS)
                    .describeNamespace(DescribeNamespaceRequest.newBuilder().setNamespace(namespace).build());
            log.answered();
            return Health.up().build();
        } catch (StatusRuntimeException e) {
            log.failed(e);
            return Health.down().build();
        }
    }

    @Override
    public void close() {
        service.shutdownNow();
    }
}
