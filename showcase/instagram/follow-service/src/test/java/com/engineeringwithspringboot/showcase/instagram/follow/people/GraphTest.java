package com.engineeringwithspringboot.showcase.instagram.follow.people;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.engineeringwithspringboot.showcase.instagram.follow.support.Calls;
import com.engineeringwithspringboot.showcase.instagram.follow.support.Contracts;
import com.engineeringwithspringboot.showcase.instagram.follow.support.FollowTest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;

/** What feed-service asks (contracts/openapi/internal-api.yaml). */
class GraphTest extends FollowTest {

    @Test
    void anAccount() {
        var ben = somebody("ben");
        follow(somebody("ana"), ben);
        var reply = ask("/internal/people/" + ben);
        assertThat(Contracts.answer("internal-api", "account", reply.body())).isEmpty();
        assertThat(reply.body().get("followers").asInt()).isEqualTo(1);
        assertThat(reply.body().get("popular").asBoolean()).isFalse();
        isProblem(ask("/internal/people/nobody-here"), 404, "not-found");
    }

    @Test
    void followersAndFollowingInPages() {
        var ben = somebody("ben");
        var fans = IntStream.range(0, 4).mapToObj(i -> somebody("fan")).sorted().toList();
        fans.forEach(fan -> follow(fan, ben));
        assertThat(pages("followers", ben, 3)).containsExactly(fans.subList(0, 3), fans.subList(3, 4));
        assertThat(pages("followers", ben, 2)).as("no empty page after the last").containsExactly(fans.subList(0, 2), fans.subList(2, 4));

        var ana = somebody("ana");
        var followed = IntStream.range(0, 4).mapToObj(i -> somebody("author")).sorted().toList();
        followed.forEach(author -> follow(ana, author));
        assertThat(pages("following", ana, 2)).containsExactly(followed.subList(0, 2), followed.subList(2, 4));
        assertThat(pages("following", ben, 2)).containsExactly(List.of());
        isProblem(ask("/internal/people/" + ben + "/followers"), 400, "invalid-request");
        isProblem(ask("/internal/people/" + ben + "/followers?limit=1001"), 400, "invalid-request");
        isProblem(ask("/internal/people/" + ben + "/following?limit=0"), 400, "invalid-request");
        isProblem(ask("/internal/people/" + ben + "/following?limit=5&after=Not*"), 400, "invalid-request");
    }

    private List<List<String>> pages(String direction, String person, int limit) {
        var pages = new ArrayList<List<String>>();
        String next = null;
        do {
            var page = ask("/internal/people/" + person + "/" + direction + "?limit=" + limit + (next == null ? "" : "&after=" + next)).body();
            assertThat(Contracts.answer("internal-api", direction, page)).isEmpty();
            pages.add(page.get("personIds").valueStream().map(id -> id.asString()).toList());
            next = page.get("next").asString(null);
        } while (next != null);
        return pages;
    }

    /** A worker decides by this what to do to a feed: an old answer would leave a hole there. */
    @Test
    void howTheyStandIsReadConsistently() {
        var ana = somebody("ana");
        var star = somebody("star");
        follow(somebody("fan"), star);
        follow(somebody("fan"), star);
        follow(ana, star);
        try (var reads = Calls.watch(call -> call instanceof GetItemRequest)) {
            var reply = ask("/internal/people/" + ana + "/following/" + star);
            assertThat(Contracts.answer("internal-api", "standing", reply.body())).isEmpty();
            assertThat(reply.body().get("follows").asBoolean()).isTrue();
            assertThat(reply.body().get("popular").asBoolean()).isTrue();
            assertThat(reads.seen()).hasSize(2).allSatisfy(read -> assertThat(((GetItemRequest) read).consistentRead()).isTrue());
        }
        try (var reads = Calls.watch(call -> call instanceof QueryRequest)) {
            ask("/internal/people/" + ana + "/following?limit=10");
            assertThat(reads.seen()).hasSize(1).allSatisfy(read -> assertThat(((QueryRequest) read).consistentRead()).isTrue());
        }
        var strangers = ask("/internal/people/nobody-here/following/nor-here");
        assertThat(strangers.status()).isEqualTo(200);
        assertThat(strangers.body().get("follows").asBoolean()).isFalse();
        assertThat(strangers.body().get("popular").asBoolean()).isFalse();
    }

    @Test
    void thePopularAmongThoseTheyFollow() {
        var store = mock(Accounts.class);
        var follows = mock(Follows.class);
        var now = new AtomicReference<>(Instant.parse("2027-01-02T09:00:00Z"));
        when(follows.followedBy("ana")).thenReturn(Set.of("ben", "star", "idol"));
        when(store.popular()).thenReturn(Set.of("star", "somebody-else"));
        var popular = new PopularAccounts(store, follows, now::get);
        assertThat(popular.followedBy("ana")).containsExactly("star");

        when(store.popular()).thenReturn(Set.of("star", "idol"));
        now.updateAndGet(t -> t.plusMillis(4_999));
        assertThat(popular.followedBy("ana")).as("the list is kept").containsExactly("star");
        now.updateAndGet(t -> t.plus(Duration.ofMillis(1)));
        assertThat(popular.followedBy("ana")).as("for 5 s").containsExactly("idol", "star");

        var ana = somebody("ana");
        var reply = ask("/internal/people/" + ana + "/popular-following");
        assertThat(Contracts.answer("internal-api", "popularFollowing", reply.body())).isEmpty();
    }
}
