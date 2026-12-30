package com.engineeringwithspringboot.jobscheduler.systemtests.support;

import java.util.ArrayList;
import java.util.List;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;
import software.amazon.awssdk.services.sqs.model.SendMessageBatchRequestEntry;

/** The queues, as an operator sees them: how much is in them, and messages sent by hand. */
public final class Queue {

    private static final SqsClient SQS = SqsClient.builder().endpointOverride(Infra.sqs()).region(Region.EU_WEST_1)
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("tests", "tests"))).build();

    private Queue() {
    }

    static void create(String queue) {
        SQS.createQueue(b -> b.queueName(queue));
    }

    public static void send(String queue, String body) {
        send(queue, List.of(body));
    }

    public static void send(String queue, List<String> bodies) {
        var url = url(queue);
        for (int i = 0; i < bodies.size(); i += 10) {
            var entries = new ArrayList<SendMessageBatchRequestEntry>();
            for (var body : bodies.subList(i, Math.min(i + 10, bodies.size()))) {
                entries.add(SendMessageBatchRequestEntry.builder().id("m" + entries.size()).messageBody(body).build());
            }
            var response = SQS.sendMessageBatch(b -> b.queueUrl(url).entries(entries));
            if (!response.failed().isEmpty()) {
                throw new IllegalStateException(response.failed().toString());
            }
        }
    }

    /** Waiting, delayed, or in somebody's hands. */
    public static int messages(String queue) {
        var url = url(queue);
        var counts = List.of(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES,
                QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE,
                QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_DELAYED);
        return SQS.getQueueAttributes(b -> b.queueUrl(url).attributeNames(counts)).attributes().values().stream()
                .mapToInt(Integer::parseInt).sum();
    }

    private static String url(String queue) {
        return SQS.getQueueUrl(b -> b.queueName(queue)).queueUrl();
    }
}
