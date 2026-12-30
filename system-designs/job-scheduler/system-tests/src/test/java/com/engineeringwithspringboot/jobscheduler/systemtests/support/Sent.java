package com.engineeringwithspringboot.jobscheduler.systemtests.support;

import com.engineeringwithspringboot.jobscheduler.schedule.aws.SqsInterceptor;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import software.amazon.awssdk.core.SdkRequest;
import software.amazon.awssdk.core.SdkResponse;
import software.amazon.awssdk.core.interceptor.Context;
import software.amazon.awssdk.core.interceptor.ExecutionAttribute;
import software.amazon.awssdk.core.interceptor.ExecutionAttributes;
import software.amazon.awssdk.services.sqs.model.BatchResultErrorEntry;
import software.amazon.awssdk.services.sqs.model.SendMessageBatchRequest;
import software.amazon.awssdk.services.sqs.model.SendMessageBatchRequestEntry;
import software.amazon.awssdk.services.sqs.model.SendMessageBatchResponse;
import tools.jackson.databind.json.JsonMapper;

/**
 * What schedule-service sent to the workers and SQS took, and when each run will start by that: the time on the
 * service's clock, plus the message's delay. It can also make the next batches go wrong.
 */
public final class Sent implements SqsInterceptor {

    /** {@code starts}: when the message becomes visible. */
    public record Message(String runId, String jobId, Instant due, Instant starts) {

        public Duration late() {
            return Duration.between(due, starts);
        }
    }

    private static final ExecutionAttribute<List<SendMessageBatchRequestEntry>> REFUSED =
            new ExecutionAttribute<>("refused");

    private final InstantSource clock;
    private final List<Message> messages = new CopyOnWriteArrayList<>();
    private final AtomicBoolean dieBefore = new AtomicBoolean();
    private final AtomicBoolean dieAfter = new AtomicBoolean();
    private final AtomicInteger toRefuse = new AtomicInteger();
    private volatile String only = "";
    private volatile boolean down;
    private volatile Runnable beforeSending = () -> { };

    public Sent(InstantSource clock) {
        this.clock = clock;
    }

    public List<Message> messages() {
        return List.copyOf(messages);
    }

    /** Each run once, however often it was sent. */
    public Set<String> runs() {
        var runs = new HashSet<String>();
        messages.forEach(m -> runs.add(m.runId()));
        return runs;
    }

    public List<Message> of(String jobId) {
        return messages.stream().filter(m -> m.jobId().equals(jobId)).toList();
    }

    /** The next trouble is for a batch with this job in it. */
    public Sent forJob(String jobId) {
        only = jobId;
        return this;
    }

    /** The process ends right before the next batch is sent. */
    public void dieBeforeSending() {
        dieBefore.set(true);
    }

    /** The process ends right after SQS has taken the next batch. */
    public void dieAfterSending() {
        dieAfter.set(true);
    }

    /** SQS answers 200 to the next batch and takes all of it but {@code n}. */
    public void refuse(int n) {
        toRefuse.set(n);
    }

    public void down(boolean isDown) {
        down = isDown;
    }

    public void beforeSending(Runnable action) {
        beforeSending = action;
    }

    @Override
    public SdkRequest modifyRequest(Context.ModifyRequest context, ExecutionAttributes attributes) {
        if (!(context.request() instanceof SendMessageBatchRequest request)) {
            return context.request();
        }
        beforeSending.run();
        if (down) {
            throw new IllegalStateException("SQS is down (test)");
        }
        if (request.entries().stream().noneMatch(entry -> entry.messageBody().contains(only))) {
            return request;
        }
        if (dieBefore.compareAndSet(true, false)) {
            throw new IllegalStateException("died before sending (test)");
        }
        int refuse = Math.min(toRefuse.getAndSet(0), request.entries().size() - 1);
        if (refuse <= 0) {
            return request;
        }
        var refused = request.entries().stream().filter(entry -> entry.messageBody().contains(only)).limit(refuse).toList();
        attributes.putAttribute(REFUSED, refused);
        return request.toBuilder().entries(request.entries().stream().filter(entry -> !refused.contains(entry)).toList())
                .build();
    }

    @Override
    public SdkResponse modifyResponse(Context.ModifyResponse context, ExecutionAttributes attributes) {
        if (!(context.request() instanceof SendMessageBatchRequest request)) {
            return context.response();
        }
        var now = clock.instant();
        for (var entry : request.entries()) {
            var body = JsonMapper.shared().readTree(entry.messageBody());
            messages.add(new Message(body.get("runId").asString(), body.get("jobId").asString(),
                    Instant.parse(body.get("due").asString()), now.plusSeconds(entry.delaySeconds())));
        }
        if (request.entries().stream().anyMatch(entry -> entry.messageBody().contains(only))
                && dieAfter.compareAndSet(true, false)) {
            throw new IllegalStateException("died after sending (test)");
        }
        var refused = attributes.getAttribute(REFUSED);
        if (refused == null) {
            return context.response();
        }
        var failed = new ArrayList<BatchResultErrorEntry>();
        refused.forEach(entry -> failed.add(BatchResultErrorEntry.builder().id(entry.id()).code("InternalError")
                .senderFault(false).build()));
        return ((SendMessageBatchResponse) context.response()).toBuilder().failed(failed).build();
    }
}
