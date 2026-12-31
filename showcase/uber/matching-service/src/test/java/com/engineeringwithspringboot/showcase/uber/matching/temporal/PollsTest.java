package com.engineeringwithspringboot.showcase.uber.matching.temporal;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.matching.MatchingProperties;
import com.engineeringwithspringboot.showcase.uber.matching.search.Rules;
import io.grpc.Channel;
import io.grpc.Grpc;
import io.grpc.InsecureChannelCredentials;
import io.grpc.InsecureServerCredentials;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import io.temporal.api.workflowservice.v1.DescribeNamespaceRequest;
import io.temporal.api.workflowservice.v1.DescribeNamespaceResponse;
import io.temporal.api.workflowservice.v1.GetSystemInfoRequest;
import io.temporal.api.workflowservice.v1.GetSystemInfoResponse;
import io.temporal.api.workflowservice.v1.PollActivityTaskQueueRequest;
import io.temporal.api.workflowservice.v1.PollActivityTaskQueueResponse;
import io.temporal.api.workflowservice.v1.PollWorkflowTaskQueueRequest;
import io.temporal.api.workflowservice.v1.PollWorkflowTaskQueueResponse;
import io.temporal.api.workflowservice.v1.WorkflowServiceGrpc;
import io.temporal.opentracing.OpenTracingOptions;
import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Temporal answers, but refuses to hand out work: the log says why, once, and once that it works again. */
@ExtendWith(OutputCaptureExtension.class)
class PollsTest {

    private volatile boolean refuses = true;

    @Test
    void saysWhyItGetsNoWork(CapturedOutput log) throws Exception {
        var server = Grpc.newServerBuilderForPort(0, InsecureServerCredentials.create()).addService(new Frontend()).build().start();
        var polls = new Polls();
        var channel = Grpc.newChannelBuilder("127.0.0.1:" + server.getPort(), InsecureChannelCredentials.create()).intercept(polls).build();
        var link = new TemporalLink(properties(server.getPort()), OpenTracingOptions.getDefaultInstance(), polls);
        try {
            for (int i = 0; i < 3; i++) {
                ask(channel);
                assertThat(link.health().getStatus().getCode()).isEqualTo("DOWN");
            }
            assertThat(log).containsOnlyOnce("Temporal isn't answering").contains("PERMISSION_DENIED: no work for you").doesNotContain("is back");

            refuses = false;
            for (int i = 0; i < 3; i++) {
                ask(channel);
                assertThat(link.health().getStatus().getCode()).isEqualTo("UP");
            }
            assertThat(log).containsOnlyOnce("Temporal isn't answering").containsOnlyOnce("Temporal is back");
        } finally {
            link.close();
            channel.shutdownNow();
            server.shutdownNow();
        }
    }

    private static void ask(Channel channel) {
        var stub = WorkflowServiceGrpc.newBlockingStub(channel);
        stub.pollWorkflowTaskQueue(PollWorkflowTaskQueueRequest.getDefaultInstance());
        stub.pollActivityTaskQueue(PollActivityTaskQueueRequest.getDefaultInstance());
    }

    private static MatchingProperties properties(int port) {
        var nobody = new MatchingProperties.Peer(URI.create("http://127.0.0.1:1"), "a-token-of-a-good-length");
        return new MatchingProperties(null, new MatchingProperties.Temporal("127.0.0.1:" + port, "default", "matching"),
                new Rules(Duration.ofSeconds(2), Duration.ofSeconds(1), 3_000, 10_000, 10, Duration.ofSeconds(5)), nobody, nobody, nobody);
    }

    private final class Frontend extends WorkflowServiceGrpc.WorkflowServiceImplBase {

        @Override
        public void getSystemInfo(GetSystemInfoRequest request, StreamObserver<GetSystemInfoResponse> answer) {
            answer.onNext(GetSystemInfoResponse.getDefaultInstance());
            answer.onCompleted();
        }

        @Override
        public void describeNamespace(DescribeNamespaceRequest request, StreamObserver<DescribeNamespaceResponse> answer) {
            answer.onNext(DescribeNamespaceResponse.getDefaultInstance());
            answer.onCompleted();
        }

        @Override
        public void pollWorkflowTaskQueue(PollWorkflowTaskQueueRequest request, StreamObserver<PollWorkflowTaskQueueResponse> answer) {
            handOut(PollWorkflowTaskQueueResponse.getDefaultInstance(), answer);
        }

        @Override
        public void pollActivityTaskQueue(PollActivityTaskQueueRequest request, StreamObserver<PollActivityTaskQueueResponse> answer) {
            handOut(PollActivityTaskQueueResponse.getDefaultInstance(), answer);
        }

        private <A> void handOut(A nothing, StreamObserver<A> answer) {
            if (refuses) {
                answer.onError(Status.PERMISSION_DENIED.withDescription("no work for you").asRuntimeException());
            } else {
                answer.onNext(nothing);
                answer.onCompleted();
            }
        }
    }
}
