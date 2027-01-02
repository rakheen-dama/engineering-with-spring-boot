package com.engineeringwithspringboot.showcase.instagram.post;

import static com.engineeringwithspringboot.showcase.instagram.post.support.Person.file;
import static com.engineeringwithspringboot.showcase.instagram.post.support.Person.newKey;
import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.instagram.post.support.Ids;
import com.engineeringwithspringboot.showcase.instagram.post.support.PostTest;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

/** Gap 6: DynamoDB answers, and this service's tables aren't there, as at a first start. That is "not yet", and nobody's mistake. */
@TestPropertySource(properties = "POST_ACCESS_KEY=postempty")
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class EmptyStoreTest extends PostTest {

    @Test
    void withoutItsTablesItSaysSo(CapturedOutput output) {
        for (var table : List.of("drafts", "posts")) {
            dynamoDb.deleteTable(b -> b.tableName(table));
            dynamoDb.waiter().waitUntilTableNotExists(b -> b.tableName(table));
        }
        var id = Ids.timed(Instant.now());
        isProblem(api.get(ben.id(), "/api/drafts"), 503, "database-unavailable");
        isProblem(ben.announce(newKey(), file("photo", "x", 1)), 503, "database-unavailable");
        isProblem(ben.get(id), 503, "database-unavailable");
        isProblem(ben.start(id, "run-1"), 503, "database-unavailable");
        isProblem(api.get(ben.id(), "/api/posts/" + id), 503, "database-unavailable");
        isProblem(api.get(ben.id(), "/api/people/ana/posts"), 503, "database-unavailable");
        isProblem(api.send("POST", FEED, null, "/internal/authors/posts", "{\"authorIds\":[\"ana\",\"ben\"],\"limit\":1}"), 503, "database-unavailable");
        assertThat(output.getAll()).doesNotContain("unexpected error");
    }
}
