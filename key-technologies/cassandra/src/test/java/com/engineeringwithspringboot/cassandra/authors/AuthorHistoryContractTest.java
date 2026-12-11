package com.engineeringwithspringboot.cassandra.authors;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.cassandra.CassandraIntegrationTest;
import com.engineeringwithspringboot.cassandra.messages.Message;
import com.engineeringwithspringboot.cassandra.support.Cql;
import com.engineeringwithspringboot.cassandra.support.Ids;
import com.engineeringwithspringboot.cassandra.support.Trace;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 2: an author's latest messages, across channels, reading little more than the rows the author wrote.
 * 20 channels of 20 messages; 10 authors take turns, so each wrote 40.
 */
@CassandraIntegrationTest
public abstract class AuthorHistoryContractTest {

    static final int CHANNELS = 20, PER_CHANNEL = 20, AUTHORS = 10, PAGE = 10;
    static final int BY_EACH_AUTHOR = CHANNELS * PER_CHANNEL / AUTHORS;

    @Autowired Map<String, AuthorHistory> strategies;
    @Autowired Cql cql;

    protected abstract String strategy();

    AuthorHistory history() {
        return strategies.get(strategy());
    }

    record Asked(List<Message> written, List<Message> page, Trace trace) {
    }

    Asked postThenAsk() {
        var authors = new ArrayList<Long>();
        for (int a = 0; a < AUTHORS; a++) authors.add(Ids.fresh());
        long author = authors.getFirst();
        var written = new ArrayList<Message>();
        int n = 0;
        for (int c = 0; c < CHANNELS; c++) {
            long channel = Ids.fresh();
            for (int m = 0; m < PER_CHANNEL; m++, n++) {
                var posted = history().post(channel, authors.get(n % AUTHORS), "message " + n);
                if (posted.authorId() == author) written.add(posted);
            }
        }
        var traced = cql.traced(() -> history().latest(author, PAGE));
        return new Asked(written, traced.result(), Trace.of(cql.session(), traced.executions()));
    }

    @Test
    void theAuthorsLatestMessagesComeBackNewestFirst() {
        var asked = postThenAsk();
        var expected = asked.written().reversed().subList(0, PAGE);
        assertThat(asked.page()).extracting(Message::content)
                .containsExactlyElementsOf(expected.stream().map(Message::content).toList());
    }

    @Test
    void readsLittleMoreThanTheAuthorsOwnRows() {
        var asked = postThenAsk();
        assertThat(asked.trace().mostLiveRowsByOneReplica())
                .as("the most rows any one replica read for one author's page. The author wrote %d of the %d"
                                + " messages (and other tests wrote more). %d range scans. %s", BY_EACH_AUTHOR,
                        CHANNELS * PER_CHANNEL, asked.trace().rangeScans(), asked.trace())
                .isLessThanOrEqualTo(BY_EACH_AUTHOR);
    }
}
