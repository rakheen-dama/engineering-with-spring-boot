package com.engineeringwithspringboot.newsfeed.feed.fanout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.engineeringwithspringboot.newsfeed.feed.trace.TraceContexts;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;

/** A deploy stops the workers. No message may be dropped, and none left hidden for nothing. */
@Timeout(20)
@SuppressWarnings("unchecked")
class QueueListenerStopTest {

    private final SqsClient sqs = mock(SqsClient.class);
    private final TraceContexts traces = mock(TraceContexts.class);
    private final CountDownLatch polling = new CountDownLatch(1);
    private final CountDownLatch messageComes = new CountDownLatch(1);
    private final AtomicInteger handled = new AtomicInteger();

    private QueueListener listener() {
        doAnswer(call -> {
            call.<Runnable>getArgument(2).run();
            return null;
        }).when(traces).continueTrace(any(), anyString(), any());
        when(sqs.receiveMessage(any(Consumer.class))).thenAnswer(call -> {
            polling.countDown();
            messageComes.await();
            return ReceiveMessageResponse.builder().messages(Message.builder().body("work").build()).build();
        });
        return new QueueListener(sqs, traces, "test", "queue", 1, Duration.ofSeconds(5), body -> handled.incrementAndGet());
    }

    /** The poll was under way when the stop came, and then it is given a message. */
    @Test
    void theMessageOfTheLastPollIsHandled() throws InterruptedException {
        var listener = listener();
        listener.start();
        polling.await();
        var stopped = CompletableFuture.runAsync(listener::stop);
        messageComes.countDown();
        stopped.join();
        assertThat(handled).as("messages handled").hasValueGreaterThanOrEqualTo(1);
        verify(sqs, times(handled.get())).deleteMessage(any(Consumer.class));
    }

    /** Three listeners that wait one after another would take three long polls. */
    @Test
    void oneListenersPollDoesNotHoldUpTheStopOfTheOthers() throws InterruptedException {
        var listener = listener();
        listener.start();
        polling.await();
        var done = new CountDownLatch(1);
        listener.stop(done::countDown);                       // returns, although the poll goes on
        assertThat(done.getCount()).isEqualTo(1);
        messageComes.countDown();
        done.await();
    }
}
