package com.engineeringwithspringboot.newsfeed.follows.aws;

import java.util.Map;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.MessageAttributeValue;

/**
 * Sends to one queue. feed-service, which reads the queues, creates them; until it has, sending fails and whoever sends
 * tries again (the stream relay does, from its checkpoint).
 */
public class Outbound {

    private final SqsClient sqs;
    private final String queue;
    private volatile String url;

    public Outbound(SqsClient sqs, String queue) {
        this.sqs = sqs;
        this.queue = queue;
    }

    public void send(String body, String traceparent) {
        if (url == null) {
            url = sqs.getQueueUrl(b -> b.queueName(queue)).queueUrl();
        }
        var attributes = traceparent == null ? Map.<String, MessageAttributeValue>of() : Map.of("traceparent",
                MessageAttributeValue.builder().dataType("String").stringValue(traceparent).build());
        sqs.sendMessage(b -> b.queueUrl(url).messageBody(body).messageAttributes(attributes));
    }
}
