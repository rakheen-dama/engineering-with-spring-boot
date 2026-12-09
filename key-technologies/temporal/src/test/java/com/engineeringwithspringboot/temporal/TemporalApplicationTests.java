package com.engineeringwithspringboot.temporal;

import static org.assertj.core.api.Assertions.assertThat;

import io.temporal.api.workflowservice.v1.GetSystemInfoRequest;
import io.temporal.serviceclient.WorkflowServiceStubs;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@TemporalIntegrationTest
class TemporalApplicationTests {

    @Autowired WorkflowServiceStubs service;
    @Autowired TemporalStore store;
    @Autowired JdbcClient jdbc;

    @Test
    void runsTheSameClusterAsCompose() {
        assertThat(service.blockingStub().getSystemInfo(GetSystemInfoRequest.getDefaultInstance()).getServerVersion())
                .isEqualTo(TestcontainersConfiguration.TEMPORAL_VERSION);
        assertThat(store.shardCount()).isEqualTo(16);
        assertThat(jdbc.sql("SHOW server_version").query(String.class).single()).startsWith("18.");
    }
}
