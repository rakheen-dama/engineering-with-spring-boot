package com.engineeringwithspringboot.elasticsearch.concurrency;

import static org.assertj.core.api.Assertions.assertThat;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.engineeringwithspringboot.elasticsearch.ElasticsearchIntegrationTest;
import com.engineeringwithspringboot.elasticsearch.Race;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Map;

@ElasticsearchIntegrationTest
public abstract class StockContractTest {

    static final int COPIES = 100;
    static final int BUYERS = 50;

    @Autowired Map<String, StockSeller> strategies;
    @Autowired ElasticsearchClient client;

    protected abstract String strategy();

    StockSeller seller() {
        return strategies.get(strategy());
    }

    @BeforeEach
    void restock() throws Exception {
        seller().createIndex();
        seller().restock(new StockedBook("dune", "Dune", COPIES));
    }

    @Test
    void everySaleTakesExactlyOneCopy() throws Exception {
        Race.run(BUYERS, buyer -> seller().sellOne("dune"));

        var doc = client.get(g -> g.index(StockSeller.INDEX).id("dune"), StockedBook.class);
        assertThat(doc.source().stock())
                .as("stock after %d concurrent sales of one copy (_version %d)", BUYERS, doc.version())
                .isEqualTo(COPIES - BUYERS);
        assertThat(doc.version()).as("one new _version per sale").isEqualTo(1L + BUYERS);
    }
}
