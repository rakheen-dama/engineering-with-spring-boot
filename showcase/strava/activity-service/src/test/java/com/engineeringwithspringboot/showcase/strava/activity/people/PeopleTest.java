package com.engineeringwithspringboot.showcase.strava.activity.people;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.strava.activity.support.ActivityTest;
import com.engineeringwithspringboot.showcase.strava.activity.support.Contract;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class PeopleTest extends ActivityTest {

    @Test
    void introducingOneself() {
        var ada = athlete();
        var path = "/api/athletes/" + ada;
        var saved = api.put(ada, path, "{\"name\":\"  Ada  \",\"country\":\"NO\"}").ok();
        Contract.fits("put", "/api/athletes/{athleteId}", saved);
        assertThat(saved.text("name")).isEqualTo("Ada");
        assertThat(api.put(ada, path, "{\"name\":\"" + "🏃".repeat(40) + "\",\"country\":\"NO\"}").ok().text("name")).hasSize(80);
        api.put(ada, path, "{\"name\":\"" + "a".repeat(41) + "\",\"country\":\"NO\"}").isInvalid("name");
        api.put(ada, path, "{\"name\":\"   \",\"country\":\"NO\"}").isInvalid("name");
        api.put(ada, path, "{\"name\":\"a\\nb\",\"country\":\"NO\"}").isInvalid("name");
        api.put(ada, path, "{\"name\":\"a\\u0000b\",\"country\":\"NO\"}").isInvalid("name");
        api.put(ada, path, "{\"name\":7,\"country\":\"NO\"}").isInvalid("name");
        api.put(ada, path, "{\"country\":\"NO\"}").isInvalid("name");
        api.put(ada, path, "{\"name\":\"Ada\",\"country\":\"no\"}").isInvalid("country");
        api.put("Ada", "/api/athletes/Ada", "{\"name\":\"Ada\",\"country\":\"NO\"}").isInvalid("athleteId");
        assertThat(api.get(ada, "/api/athletes?ids=" + ada).body().at("/items/0/country").asString()).isEqualTo("NO");
    }

    @Test
    void namesById() {
        var ada = athlete();
        var others = IntStream.range(0, 6).mapToObj(i -> athlete()).toList();
        var answer = api.get(ada, "/api/athletes?ids=" + String.join(",", others) + ",nobody-there," + others.getFirst()).ok();
        Contract.fits("get", "/api/athletes", answer);
        assertThat(answer.body().get("items").valueStream().map(a -> a.get("athleteId").asString())).containsExactlyInAnyOrderElementsOf(others);
        api.get(ada, "/api/athletes?ids=" + IntStream.range(0, 101).mapToObj(i -> "a" + i).collect(Collectors.joining(","))).isInvalid("ids");
        api.get(ada, "/api/athletes?ids=Ada").isInvalid("ids");
        api.get(ada, "/api/athletes?ids=").isInvalid("ids");
        api.get(ada, "/api/athletes").isProblem(400, "invalid-request");
    }

    /** The switcher asks before anybody is anybody. */
    @Test
    void everybodyByName() {
        athlete();
        var answer = api.get(null, "/api/people").ok();
        Contract.fits("get", "/api/people", answer);
        assertThat(answer.body().get("items").valueStream().map(a -> a.get("name").asString().toLowerCase()).toList())
                .isNotEmpty().isSorted().hasSizeLessThanOrEqualTo(100);
    }
}
