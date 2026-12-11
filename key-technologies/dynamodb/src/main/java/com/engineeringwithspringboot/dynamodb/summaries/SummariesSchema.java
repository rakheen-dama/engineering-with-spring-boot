package com.engineeringwithspringboot.dynamodb.summaries;

import static com.engineeringwithspringboot.dynamodb.support.Keys.compositeTable;
import static com.engineeringwithspringboot.dynamodb.support.Keys.simpleTable;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.StreamViewType;

@Configuration(proxyBeanMethods = false)
class SummariesSchema {

    /** stream: the log, with a change stream that carries each new item. */
    static final String LOG = "chat-log";
    /** dual-write: the same log, no stream. */
    static final String LOG_DUAL_WRITE = "chat-log-dual-write";
    static final String SUMMARIES = "chat-summaries";
    /**
     * stream: one marker per message counted, so a record read twice is counted once. Keyed like the log
     * ({@code chat_id}, {@code message_id}): any message the log could store has a marker key that fits.
     */
    static final String APPLIED = "chat-summaries-applied";
    /** The projector's position in each stream shard. */
    static final String CHECKPOINTS = "stream-checkpoints";

    @ConfigurationProperties("ewsb.stream")
    record StreamProperties(Duration pollInterval) {
    }

    @Bean
    CreateTableRequest chatLogTable() {
        return compositeTable(LOG, "chat_id", "message_id").toBuilder()
                .streamSpecification(s -> s.streamEnabled(true).streamViewType(StreamViewType.NEW_IMAGE))
                .build();
    }

    @Bean
    CreateTableRequest chatLogDualWriteTable() {
        return compositeTable(LOG_DUAL_WRITE, "chat_id", "message_id");
    }

    @Bean
    CreateTableRequest chatSummariesTable() {
        return simpleTable(SUMMARIES, "chat_id");
    }

    @Bean
    CreateTableRequest chatSummariesAppliedTable() {
        return compositeTable(APPLIED, "chat_id", "message_id");
    }

    @Bean
    CreateTableRequest streamCheckpointsTable() {
        return simpleTable(CHECKPOINTS, "shard_id");
    }

    @Bean
    ChatLogHook chatLogHook() {
        return ChatLogHook.NONE;
    }

    @Bean
    ProjectorHook projectorHook() {
        return ProjectorHook.NONE;
    }
}
