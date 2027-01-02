package com.engineeringwithspringboot.showcase.instagram.follow.relay;

import com.engineeringwithspringboot.showcase.instagram.follow.support.OutageLog;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.MessageAttributeValue;
import software.amazon.awssdk.services.sqs.model.QueueDoesNotExistException;
import software.amazon.awssdk.services.sqs.model.SendMessageBatchRequestEntry;

/** One queue, for sending. Who reads it creates it, so it may not be there yet. */
final class Outbox {

    static final int BATCH = 10;                       // the most SQS takes at once

    /** SQS took some of a batch and not the others: all of it is sent again. */
    static final class NotTaken extends RuntimeException {
        NotTaken(String queue, String why) {
            super(queue + " refused part of a batch: " + why, null, false, false);
        }
    }

    private final SqsClient sqs;
    private final String queue;
    private final OutageLog missing;
    private String url;

    Outbox(SqsClient sqs, String queue) {
        this.sqs = sqs;
        this.queue = queue;
        this.missing = new OutageLog(LoggerFactory.getLogger(Outbox.class), "the queue " + queue);
    }

    /** Returns once SQS has all of them, {@value #BATCH} at most. */
    void send(List<Message> messages) {
        if (messages.isEmpty()) {
            return;
        }
        try {
            if (url == null) {
                url = sqs.getQueueUrl(b -> b.queueName(queue)).queueUrl();
            }
            var answer = sqs.sendMessageBatch(b -> b.queueUrl(url)
                    .entries(IntStream.range(0, messages.size()).mapToObj(i -> entry(i, messages.get(i))).toList()));
            missing.answered();
            if (!answer.failed().isEmpty()) {
                throw new NotTaken(queue, answer.failed().getFirst().code());
            }
        } catch (QueueDoesNotExistException e) {
            url = null;
            missing.failed(e);
            throw e;
        }
    }

    private static SendMessageBatchRequestEntry entry(int i, Message message) {
        var entry = SendMessageBatchRequestEntry.builder().id(Integer.toString(i)).messageBody(message.body());
        if (message.traceparent() != null) {
            entry.messageAttributes(Map.of("traceparent",
                    MessageAttributeValue.builder().dataType("String").stringValue(message.traceparent()).build()));
        }
        return entry.build();
    }
}
