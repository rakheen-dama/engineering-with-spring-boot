package com.engineeringwithspringboot.elasticsearch;

import static org.assertj.core.api.Assertions.assertThat;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@ElasticsearchIntegrationTest
class ElasticsearchApplicationTests {

    @Autowired
    ElasticsearchClient client;

    @Test
    void connectsToTheSameVersionAsTheClient() throws Exception {
        assertThat(client.info().version().number()).isEqualTo("9.5.6");
    }
}
