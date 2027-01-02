package com.engineeringwithspringboot.showcase.instagram.post.drafts;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.instagram.post.posts.Kind;
import com.engineeringwithspringboot.showcase.instagram.post.support.Api;
import com.engineeringwithspringboot.showcase.instagram.post.support.Contract;
import com.engineeringwithspringboot.showcase.instagram.post.support.Person;
import com.engineeringwithspringboot.showcase.instagram.post.support.Together;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** What processing-service asks, over and over. */
class RunsTest extends LaterTest {

    @Test
    void eachRunIsCountedOnce() {
        var draft = ben.uploaded();
        var first = ben.start(draft, "run-1");
        Contract.fits("post", "/internal/drafts/{draftId}/start", first);
        assertThat(first.body().required("runs").asInt()).isEqualTo(1);
        assertThat(first.text("ownerId")).isEqualTo(ben.id());
        assertThat(first.body().required("sizeBytes").asInt()).isEqualTo(1000);
        var uploadedAt = first.text("uploadedAt");

        assertThat(Together.run(5, i -> ben.start(draft, "run-2"))).extracting(answer -> answer.body().required("runs").asInt()).containsOnly(2);
        for (int i = 3; i <= 6; i++) {
            assertThat(ben.start(draft, "run-" + i).body().required("runs").asInt()).isEqualTo(i);
        }
        assertThat(ben.start(draft, "run-6").text("uploadedAt")).isEqualTo(uploadedAt);
    }

    /** An earlier run may still be at it when the next one begins, and ask again: a count too high would refuse the file too early. */
    @Test
    void alsoWhenItAsksAgainAfterAnotherOne() {
        var draft = ben.uploaded();
        for (var run : List.of("run-1", "run-2", "run-1", "run-2", "run-1")) {
            var answer = ben.start(draft, run);
            assertThat(answer.body().required("start").asBoolean()).isTrue();
            assertThat(answer.body().required("runs").asInt()).as(run).isLessThanOrEqualTo(2);
        }
        assertThat(ben.start(draft, "run-3").body().required("runs").asInt()).isEqualTo(3);
    }

    @Test
    void noIsAnAnswerToo() {
        var draft = ben.processing();
        ben.refused(draft, "damaged");
        var no = ben.start(draft, "run-2");
        Contract.fits("post", "/internal/drafts/{draftId}/start", no);
        assertThat(no.body().toString()).isEqualTo("{\"start\":false,\"reason\":\"already-refused\"}");
        for (var unknown : List.of("74784566-a7e2-847d-a22d-52f383469a75", "not-an-id")) {
            assertThat(ben.start(unknown, "run-1").body().toString()).isEqualTo("{\"start\":false,\"reason\":\"unknown-draft\"}");
            isProblem(ben.ready(unknown), 404, "not-found");
            isProblem(ben.refused(unknown, "damaged"), 404, "not-found");
        }
        var early = ben.start(ben.sent(), "run-1");
        isProblem(early, 409, "draft-not-uploaded");
        Contract.fits("post", "/internal/drafts/{draftId}/start", early);
        assertThat(early.text("draftStatus")).isEqualTo("uploading");
    }

    @Test
    void theFirstReasonStays() {
        var draft = ben.processing();
        isInvalid(ben.refused(draft, "ugly"), "reason");
        assertThat(ben.refused(draft, "too-long").status()).isEqualTo(200);
        assertThat(ben.refused(draft, "damaged").status()).isEqualTo(200);
        assertThat(ben.get(draft).body().at("/refusal/reason").asString()).isEqualTo("too-long");
    }

    /** Those that nobody seems to be working on, from both statuses, the longest first and each once, also if some move in the meantime. */
    @Test
    void waiting() {
        var quiet = IntStream.range(0, 205).mapToObj(i -> uploaded(i, i % 3 == 0)).toList();
        clock.move(Duration.ofSeconds(61));
        var fresh = uploaded(999, false);

        var seen = new ArrayList<String>();
        String after = null;
        int pages = 0;
        do {
            var page = api.send("GET", PROCESSING, null, "/internal/drafts/waiting" + (after == null ? "" : "?after=" + after), null);
            Contract.fits("get", "/internal/drafts/waiting", page);
            assertThat(page.body().required("items").size()).isLessThanOrEqualTo(100);
            page.body().required("items").forEach(item -> seen.add(item.required("draftId").asString()));
            if (pages++ == 0) {
                drafts.start(seen.getLast(), "run-x");              // the one that the next page starts after
            }
            after = page.body().required("next").asString(null);
        } while (after != null);
        assertThat(pages).isGreaterThanOrEqualTo(3);
        assertThat(seen).doesNotHaveDuplicates().doesNotContain(fresh);
        assertThat(seen).filteredOn(quiet::contains).isEqualTo(quiet);
        isInvalid(api.send("GET", PROCESSING, null, "/internal/drafts/waiting?after=x", null), "after");
    }

    /** Another instance's clock may be ahead of this one's: that list is at its end, and the other one goes on. */
    @Test
    void aPlaceThatIsLaterThanTheList() {
        var uploaded = uploaded(1, false);
        var processing = uploaded(2, true);
        clock.move(Duration.ofSeconds(61));
        var page = waiting(clock.millis() - 30_000 + "_" + uploaded + ".-");
        Contract.fits("get", "/internal/drafts/waiting", page);
        assertThat(page.body().required("items").valueStream().map(item -> item.required("draftId").asString()))
                .contains(processing).doesNotContain(uploaded);
        assertThat(page.body().required("next").isNull()).isTrue();

        isInvalid(waiting("999999999999999_" + uploaded + ".-"), "after");                 // nobody has given this out
        isInvalid(waiting("-.999999999999999_" + uploaded), "after");
        assertThat(waiting("0_" + uploaded + ".0_" + uploaded).status()).isEqualTo(200);
    }

    private Api.Reply waiting(String after) {
        return api.send("GET", PROCESSING, null, "/internal/drafts/waiting?after=" + after, null);
    }

    private String uploaded(int i, boolean processing) {
        var id = DraftId.of(ben.id(), "0123456789abcdef" + i);
        drafts.announce(id, ben.id(), Kind.PHOTO, "", 1, Person.FINGERPRINT);
        drafts.opened(id, "none");
        drafts.finishing(id);
        clock.move(Duration.ofMillis(5));
        drafts.uploaded(id);
        if (processing) {
            drafts.start(id, "run-1");
        }
        return id;
    }
}
