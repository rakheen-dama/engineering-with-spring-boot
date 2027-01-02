package com.engineeringwithspringboot.showcase.instagram.feed.work;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.engineeringwithspringboot.showcase.instagram.feed.FeedProperties;
import com.engineeringwithspringboot.showcase.instagram.feed.FeedProperties.Peer;
import com.engineeringwithspringboot.showcase.instagram.feed.FeedProperties.Role;
import com.engineeringwithspringboot.showcase.instagram.feed.stores.Tables;
import com.engineeringwithspringboot.showcase.instagram.feed.support.TraceContexts;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.ChangeMessageVisibilityRequest;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;
import software.amazon.awssdk.services.sqs.model.SqsException;

/** Starting, stopping and giving up. A deploy stops the workers: no message may be dropped, and none left hidden for nothing. */
@Timeout(30)
@ExtendWith(OutputCaptureExtension.class)
@SuppressWarnings("unchecked")
class WorkersTest {

    private static final Message MESSAGE = Message.builder().body("{\"postId\": \"01a2d5ac-3c16-7b1e-9f02-5d8c1a7e4f31\", \"authorId\": \"ben\"}")
            .receiptHandle("receipt").attributes(Map.of(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT, "2")).build();

    private final SqsClient sqs = mock(SqsClient.class);
    private final Queues queues = mock(Queues.class);
    private final FanOut fanOut = mock(FanOut.class);

    private static FeedProperties settings(Role role, Duration handling) {
        var peer = new Peer(URI.create("http://127.0.0.1:1"), "test-token-at-somebody");
        return new FeedProperties(Set.of(role), peer, peer, new FeedProperties.Queues("fanout", "chunks", "follows", "dead",
                Duration.ofSeconds(30), handling, Duration.ofSeconds(5)));
    }

    private Deliveries deliveries(FeedProperties settings) {
        var traces = mock(TraceContexts.class);
        doAnswer(call -> {
            call.<Runnable>getArgument(2).run();
            return null;
        }).when(traces).continueTrace(any(), anyString(), any());
        when(queues.there()).thenReturn(true);
        when(queues.url(anyString())).thenAnswer(call -> call.getArgument(0));
        return new Deliveries(sqs, queues, traces, fanOut, mock(FollowChanges.class), mock(Tables.class), settings);
    }

    private static <B, R> R built(B builder, Consumer<B> how, Function<B, R> build) {
        how.accept(builder);
        return build.apply(builder);
    }

    /** The poll was under way when the stop came, and then it is given a message. */
    @Test
    void theMessageOfTheLastPollIsHandled() throws Exception {
        var settings = settings(Role.WORKER, Duration.ofSeconds(20));
        var polling = new CountDownLatch(12);
        var messageComes = new CountDownLatch(1);
        var given = new AtomicBoolean();
        var deleted = new AtomicInteger();
        when(sqs.receiveMessage(any(Consumer.class))).thenAnswer(call -> {
            var poll = built(ReceiveMessageRequest.builder(), call.getArgument(0), ReceiveMessageRequest.Builder::build);
            polling.countDown();
            messageComes.await(20, TimeUnit.SECONDS);
            return poll.queueUrl().equals("fanout") && given.compareAndSet(false, true) ? ReceiveMessageResponse.builder().messages(MESSAGE).build()
                    : ReceiveMessageResponse.builder().build();
        });
        when(sqs.deleteMessage(any(Consumer.class))).thenAnswer(call -> {
            assertThat(built(DeleteMessageRequest.builder(), call.getArgument(0), DeleteMessageRequest.Builder::build).receiptHandle()).isEqualTo("receipt");
            deleted.incrementAndGet();
            return null;
        });
        var workers = new Workers(sqs, queues, deliveries(settings), settings);
        workers.start();
        assertThat(polling.await(20, TimeUnit.SECONDS)).as("four threads for each queue").isTrue();
        var stopped = CompletableFuture.runAsync(workers::stop);
        while (workers.isRunning()) {
            Thread.onSpinWait();
        }
        messageComes.countDown();
        stopped.get(20, TimeUnit.SECONDS);
        verify(fanOut).newPost(any());
        assertThat(deleted).hasValue(1);
    }

    /** Four of them would have ended the four threads, and the service would have looked well. */
    @Test
    void anErrorEndsNoWorker(CapturedOutput output) {
        var settings = settings(Role.WORKER, Duration.ofSeconds(20));
        var polls = new AtomicInteger();
        when(sqs.receiveMessage(any(Consumer.class))).thenAnswer(call -> {
            var queue = built(ReceiveMessageRequest.builder(), call.getArgument(0), ReceiveMessageRequest.Builder::build).queueUrl();
            Thread.sleep(20);
            if (queue.equals("chunks") && polls.incrementAndGet() <= 8) {
                throw new NoClassDefFoundError("in a poll (test)");
            }
            return queue.equals("fanout") ? ReceiveMessageResponse.builder().messages(MESSAGE).build() : ReceiveMessageResponse.builder().build();
        });
        doThrow(new NoClassDefFoundError("in a handler (test)")).when(fanOut).newPost(any());
        var workers = new Workers(sqs, queues, deliveries(settings), settings);
        workers.start();
        try {
            verify(fanOut, timeout(10_000).atLeast(12)).newPost(any());
            verify(sqs, timeout(10_000).atLeast(12)).changeMessageVisibility(any(Consumer.class));
            await().atMost(Duration.ofSeconds(10)).until(() -> polls.get() > 12);
            assertThat(output.getAll()).contains("in a handler (test)", "in a poll (test)");
        } finally {
            workers.stop();
        }
        verify(sqs, never()).deleteMessage(any(Consumer.class));
    }

    /** A no is no outage, so nobody else says it: without a line, messages would pile up in silence. */
    @Test
    void aRefusalIsSaidOnce(CapturedOutput output) {
        var settings = settings(Role.WORKER, Duration.ofSeconds(20));
        var polls = new AtomicInteger();
        when(sqs.receiveMessage(any(Consumer.class))).thenAnswer(call -> {
            var queue = built(ReceiveMessageRequest.builder(), call.getArgument(0), ReceiveMessageRequest.Builder::build).queueUrl();
            Thread.sleep(20);
            if (queue.equals("chunks")) {
                polls.incrementAndGet();
                throw SqsException.builder().statusCode(403).message("not yours to read (test)").build();
            }
            return ReceiveMessageResponse.builder().build();
        });
        var workers = new Workers(sqs, queues, deliveries(settings), settings);
        workers.start();
        try {
            await().atMost(Duration.ofSeconds(10)).until(() -> polls.get() >= 12);
        } finally {
            workers.stop();
        }
        assertThat(output.getAll().lines().filter(line -> line.contains("not yours to read (test)"))).singleElement().asString().contains("chunks");
    }

    @Test
    void theApiHasNoWorkers() {
        var settings = settings(Role.API, Duration.ofSeconds(20));
        var workers = new Workers(sqs, queues, deliveries(settings), settings);
        workers.start();
        workers.stop();
        verify(sqs, never()).receiveMessage(any(Consumer.class));
    }

    /** Given up before the queue gives the message to somebody else, and ended before it is hidden for the next try. */
    @Test
    void aHandlerThatTakesTooLongIsGivenUp(CapturedOutput output) {
        var ended = new AtomicBoolean();
        doAnswer(call -> {
            try {
                new CountDownLatch(1).await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                ended.set(true);
            }
            return null;
        }).when(fanOut).newPost(any());
        when(sqs.changeMessageVisibility(any(Consumer.class))).thenAnswer(call -> {
            assertThat(ended).isTrue();
            assertThat(built(ChangeMessageVisibilityRequest.builder(), call.getArgument(0), ChangeMessageVisibilityRequest.Builder::build).visibilityTimeout())
                    .as("the second try").isEqualTo(4);
            return null;
        });
        deliveries(settings(Role.WORKER, Duration.ofMillis(100))).handle("fanout", MESSAGE);
        verify(sqs).changeMessageVisibility(any(Consumer.class));
        verify(sqs, never()).deleteMessage(any(Consumer.class));
        assertThat(output.getAll()).contains("took longer than 100 ms");
    }
}
