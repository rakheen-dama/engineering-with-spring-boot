package com.engineeringwithspringboot.showcase.digitalwallet.notification.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.digitalwallet.notification.NotificationProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.notification.support.NotificationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

/** What a person sees of their notifications, and that they see nobody else's. */
class InboxTest extends NotificationTest {

    private static final Instant NOON = Instant.parse("2026-12-17T12:00:00Z");

    @Autowired
    Retention retention;

    private final String ada = newUser();
    private final String ben = newUser();

    @Test
    void everybodySeesAndMarksTheirOwnOnly() {
        var adas = told(ada, 2);
        var bens = told(ben, 3);

        assertThat(movements(list(ada))).containsExactlyInAnyOrderElementsOf(adas);
        assertThat(movements(list(ben))).containsExactlyInAnyOrderElementsOf(bens);
        assertThat(list(ada).path("unread").asLong()).isEqualTo(2);

        assertThat(call(HttpMethod.POST, ada, "/api/notifications/read").getStatusCode().value()).isEqualTo(204);

        assertThat(list(ada).path("unread").asLong()).isZero();
        assertThat(list(ada).path("items").valueStream()).allMatch(item -> item.path("read").asBoolean());
        assertThat(list(ben).path("unread").asLong()).as("Ben's are as unread as they were").isEqualTo(3);
        assertThat(list(ben).path("items").valueStream()).noneMatch(item -> item.path("read").asBoolean());
        assertThat(list(newUser()).path("items").size()).as("somebody who was told nothing").isZero();
    }

    @Test
    void pagesHoldEachOneOnceEvenWhenManyHappenedAtTheSameMoment() {
        var all = told(ada, 7);                                 // all of them at noon
        told(ben, 2);
        var seen = new ArrayList<String>();
        String cursor = null;
        int pages = 0;
        do {
            var page = call(HttpMethod.GET, ada,
                    "/api/notifications?limit=3" + (cursor == null ? "" : "&cursor=" + cursor)).getBody();
            seen.addAll(movements(page));
            assertThat(page.path("unread").asLong()).isEqualTo(7);
            cursor = page.path("nextCursor").isNull() ? null : page.path("nextCursor").asString();
            pages++;
        } while (cursor != null && pages < 10);

        assertThat(pages).isEqualTo(3);
        assertThat(seen.reversed()).isEqualTo(all);
        assertThat(movements(call(HttpMethod.GET, ada, "/api/notifications?limit=3&cursor=").getBody()))
                .as("an empty cursor is none").isEqualTo(seen.subList(0, 3));
    }

    @ParameterizedTest
    @ValueSource(strings = {"limit=0", "limit=101", "limit=x", "cursor=!", "cursor=MS4y.x",
            "cursor=OTk5OTk5OTk5OTk5OTk5OS45OTk5OTk5OTk5OTk5OTk5OTk5OTk"})
    void whatItDidNotGiveOutIsRefused(String query) {
        var answer = call(HttpMethod.GET, ada, "/api/notifications?" + query);
        assertThat(answer.getStatusCode().value()).isEqualTo(400);
        assertThat(answer.getBody().path("code").asString()).isEqualTo("invalid-request");
    }

    @Test
    void itNeedsAPerson() {
        assertThat(call(HttpMethod.GET, "operator", "/api/notifications").getBody().path("code").asString())
                .isEqualTo("wrong-role");
        assertThat(call(HttpMethod.POST, "operator", "/api/notifications/read").getStatusCode().value()).isEqualTo(403);
        for (var nobody : new String[] {null, "ada", "usr_1"}) {
            var answer = call(HttpMethod.GET, nobody, "/api/notifications");
            assertThat(answer.getStatusCode().value()).isEqualTo(400);
            assertThat(answer.getBody().path("errors").get(0).path("field").asString()).isEqualTo("X-User-Id");
        }
    }

    @Test
    void theFactSaysHowLongTheNewsTook() {
        var id = told(ada, 1).getFirst();
        db.sql("UPDATE notifications SET stored_at = occurred_at + interval '240 milliseconds' WHERE movement_id = :id")
                .param("id", id).update();

        var fact = list(ada).path("items").get(0).path("facts").get(0);
        assertThat(fact.path("key").asString()).isEqualTo("notified");
        assertThat(fact.path("text").asString()).isEqualTo("notification stored 240 ms after the money moved");
    }

    @Test
    void theyAreKeptForNinetyDays() {
        var ids = told(ada, 2);
        db.sql("UPDATE notifications SET stored_at = now() - interval '91 days' WHERE movement_id = :id")
                .param("id", ids.getFirst()).update();
        db.sql("UPDATE notifications SET stored_at = now() - interval '89 days' WHERE movement_id = :id")
                .param("id", ids.getLast()).update();

        retention.deleteOld();

        assertThat(movements(list(ada))).containsExactly(ids.getLast());
        assertThatThrownBy(() -> new NotificationProperties(null, Duration.ofDays(7), Duration.ofHours(1)))
                .as("shorter than the topic keeps events").isInstanceOf(IllegalArgumentException.class);
    }

    /** Stored as the consumer stores them, all at noon; oldest first. */
    private ArrayList<String> told(String user, int count) {
        var ids = new ArrayList<String>();
        for (int i = 0; i < count; i++) {
            ids.add("mv_" + random24());
            send(user, paid(ids.get(i), user, 100, NOON));
        }
        awaitConsumed();
        return ids;
    }
}
