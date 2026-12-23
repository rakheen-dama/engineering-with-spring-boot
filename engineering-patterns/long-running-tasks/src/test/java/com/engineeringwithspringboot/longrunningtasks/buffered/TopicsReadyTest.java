package com.engineeringwithspringboot.longrunningtasks.buffered;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.ListOffsetsResult;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.KafkaFuture;
import org.apache.kafka.common.errors.NotLeaderOrFollowerException;
import org.apache.kafka.common.errors.TopicAuthorizationException;
import org.apache.kafka.common.errors.UnknownTopicOrPartitionException;
import org.junit.jupiter.api.Test;

/** A new topic is ready only once its leaders answer, not once Kafka says it was created. */
class TopicsReadyTest {

    private static final List<NewTopic> TOPICS = List.of(new NewTopic("export-jobs", 8, (short) 1));

    private final Admin admin = mock(Admin.class);

    @Test
    void waitsUntilEveryLeaderAnswers() throws Exception {
        var unknown = refused(new UnknownTopicOrPartitionException());
        var notLeader = refused(new NotLeaderOrFollowerException());
        var served = mock(ListOffsetsResult.class);
        when(served.all()).thenReturn(KafkaFuture.completedFuture(Map.of()));
        when(admin.listOffsets(any())).thenReturn(unknown, notLeader, served);

        assertThat(new TopicsReady(admin, TOPICS, Duration.ofSeconds(10)).await(TOPICS)).isTrue();
        verify(admin, times(3)).listOffsets(any());
    }

    @Test
    void givesUpInTheEnd() throws Exception {
        var notLeader = refused(new NotLeaderOrFollowerException());
        when(admin.listOffsets(any())).thenReturn(notLeader);

        assertThat(new TopicsReady(admin, TOPICS, Duration.ofMillis(300)).await(TOPICS)).isFalse();
    }

    /** Strategies that don't use Kafka must still work, so not even a permanent refusal stops the start. */
    @Test
    void aDeniedTopicDoesNotStopTheApp() throws Exception {
        var denied = refused(new TopicAuthorizationException("export-jobs"));
        when(admin.listOffsets(any())).thenReturn(denied);

        var ready = new TopicsReady(admin, TOPICS, Duration.ofSeconds(10));
        ready.start();

        assertThat(ready.isRunning()).isTrue();
        verify(admin, times(1)).listOffsets(any()); // and it isn't asked again: the answer won't change
    }

    private static ListOffsetsResult refused(Exception reason) throws Exception {
        KafkaFuture<Map<org.apache.kafka.common.TopicPartition, ListOffsetsResult.ListOffsetsResultInfo>> future = mock();
        when(future.get(anyLong(), any())).thenThrow(new ExecutionException(reason));
        var result = mock(ListOffsetsResult.class);
        when(result.all()).thenReturn(future);
        return result;
    }
}
