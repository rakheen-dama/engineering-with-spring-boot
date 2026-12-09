package com.engineeringwithspringboot.temporal;

import com.google.protobuf.util.Durations;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.temporal.api.workflowservice.v1.DescribeNamespaceRequest;
import io.temporal.api.workflowservice.v1.RegisterNamespaceRequest;
import io.temporal.serviceclient.WorkflowServiceStubs;
import java.time.Duration;
import java.time.Instant;

/**
 * A self-hosted cluster starts with no {@code default} namespace (the dev server makes one for you).
 * Registers it once and waits until the frontend can see it.
 */
final class NamespaceSetup {

    private NamespaceSetup() {
    }

    static void ensure(WorkflowServiceStubs service, String namespace) {
        var deadline = Instant.now().plus(Duration.ofMinutes(2));
        while (true) {
            try {
                service.blockingStub().describeNamespace(DescribeNamespaceRequest.newBuilder().setNamespace(namespace).build());
                return;
            } catch (StatusRuntimeException e) {
                if (Instant.now().isAfter(deadline)) throw e;
                if (e.getStatus().getCode() == Status.Code.NOT_FOUND) register(service, namespace);
                else pause(); // the frontend is still starting (UNAVAILABLE)
            }
        }
    }

    private static void register(WorkflowServiceStubs service, String namespace) {
        try {
            service.blockingStub().registerNamespace(RegisterNamespaceRequest.newBuilder()
                    .setNamespace(namespace)
                    .setWorkflowExecutionRetentionPeriod(Durations.fromDays(1))
                    .build());
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() != Status.Code.ALREADY_EXISTS) throw e;
        }
        pause(); // the namespace cache refreshes on its own schedule
    }

    private static void pause() {
        try {
            Thread.sleep(500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
