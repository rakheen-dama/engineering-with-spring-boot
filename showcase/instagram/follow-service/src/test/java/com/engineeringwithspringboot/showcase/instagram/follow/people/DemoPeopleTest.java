package com.engineeringwithspringboot.showcase.instagram.follow.people;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.instagram.follow.stores.Tables;
import com.engineeringwithspringboot.showcase.instagram.follow.support.Contracts;
import com.engineeringwithspringboot.showcase.instagram.follow.support.FollowTest;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/** contracts/README.md, "The people". An access key of its own: tables of its own. */
@TestPropertySource(properties = {"DEMO_PEOPLE=true", "POPULAR_FROM=50", "FOLLOW_ACCESS_KEY=demopeople"})
@DirtiesContext
class DemoPeopleTest extends FollowTest {

    @Autowired
    Tables tables;
    @Autowired
    Accounts accounts;
    @Autowired
    People people;

    @Test
    void theFiveAndTheGallerysFollowersAndNothingAVisitorDidIsUndone() {
        await().atMost(Duration.ofSeconds(60)).ignoreExceptions()
                .until(() -> api.get("ana", "/api/people/the-gallery").body().get("followers").asInt() == 60);
        var shown = api.get("ana", "/api/people");
        assertThat(Contracts.answer("public-api", "people", shown.body())).isEmpty();
        assertThat(shown.body().get("items").valueStream().map(p -> p.get("id").asString())).containsExactly("ana", "ben", "cleo", "dan", "the-gallery");
        assertThat(shown.body().get("items").valueStream().map(p -> p.get("name").asString())).containsExactly("Ana", "Ben", "Cleo", "Dan", "The Gallery");
        assertThat(shown.body().get("items").valueStream().filter(p -> p.get("followedByMe").asBoolean())).as("nobody follows anybody at first").isEmpty();
        assertThat(shown.body().get("items").valueStream().filter(p -> p.get("popular").asBoolean()).map(p -> p.get("id").asString())).containsExactly("the-gallery");
        assertThat(ask("/internal/people/fan-60").status()).isEqualTo(200);

        follow("ana", "the-gallery");
        follow("ana", "ben");
        unfollow("ana", "ben");
        follow("ana", "cleo");
        var seed = new DemoPeople(tables, accounts, people);                // the next start
        seed.putIn();
        seed.putIn();
        assertThat(person("the-gallery").get("followers").asInt()).isEqualTo(61);
        assertThat(person("ana").get("following").asInt()).isEqualTo(2);
        assertThat(person("cleo").get("followedByMe").asBoolean()).isTrue();
        assertThat(person("ben").get("followedByMe").asBoolean()).isFalse();
        assertThat(api.get("ana", "/api/people").body().get("items").valueStream().filter(p -> p.get("followedByMe").asBoolean())
                .map(p -> p.get("id").asString())).containsExactly("cleo", "the-gallery");
        isProblem(api.get("nobody-here", "/api/people"), 401, "person-unknown");
    }

    private JsonNode person(String id) {
        return api.get("ana", "/api/people/" + id).body();
    }
}
