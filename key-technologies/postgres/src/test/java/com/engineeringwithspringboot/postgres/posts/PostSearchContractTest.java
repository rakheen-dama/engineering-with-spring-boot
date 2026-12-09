package com.engineeringwithspringboot.postgres.posts;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.postgres.PostgresIntegrationTest;
import com.engineeringwithspringboot.postgres.db.Explain;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@PostgresIntegrationTest
public abstract class PostSearchContractTest {

    /** PostsData's planted posts: three forms of "run" (1000001 says "running" three times)... */
    static final List<Long> ABOUT_RUNNING = List.of(1000001L, 1000002L, 1000003L, 1000004L);
    /** ...and "brunch", "prune", "runway". */
    static final List<Long> ONLY_SPELLED_ALIKE = List.of(1000005L, 1000006L, 1000007L);

    @Autowired Map<String, PostSearch> strategies;
    @Autowired Explain explain;

    protected abstract String strategy();

    @Test
    void findsEveryFormOfTheWord() {
        assertThat(search("running")).containsExactlyInAnyOrderElementsOf(ABOUT_RUNNING);
    }

    @Test
    void ignoresWordsThatOnlyContainTheLetters() {
        assertThat(search("run")).containsExactlyInAnyOrderElementsOf(ABOUT_RUNNING)
                .doesNotContainAnyElementsOf(ONLY_SPELLED_ALIKE);
    }

    @Test
    void ranksTheMostRelevantFirst() {
        assertThat(search("run")).first().isEqualTo(1000001L);
    }

    @Test
    void usesTheInvertedIndex() {
        var plan = explain.plan(strategies.get(strategy()).search("running"));

        assertThat(plan.indexes()).as("plan: %s", plan).contains("posts_search_idx");
        assertThat(plan.nodes()).as("plan: %s", plan).doesNotContain("Seq Scan");
    }

    private List<Long> search(String text) {
        return explain.statement(strategies.get(strategy()).search(text)).query(Long.class).list();
    }
}
