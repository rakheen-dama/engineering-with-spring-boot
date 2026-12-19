package com.engineeringwithspringboot.showcase.youtube.video.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.youtube.video.support.Api;
import com.engineeringwithspringboot.showcase.youtube.video.support.Contract;
import com.engineeringwithspringboot.showcase.youtube.video.support.TestClips;
import com.engineeringwithspringboot.showcase.youtube.video.support.Together;
import com.engineeringwithspringboot.showcase.youtube.video.support.WholeTest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.support.SqlArrayValue;
import tools.jackson.databind.node.ObjectNode;

/** What processing-service may do to a clip, from every status, and when it does two things at once. */
class StatusTest extends WholeTest {

    /** Gap 5 and "the same event twice": whoever asks before working is told when there is nothing to do. */
    @ParameterizedTest
    @CsvSource({"opening,not-uploaded", "unfinished,not-uploaded", "ready,already-published", "refused,already-refused",
            "discarded,unknown-clip"})
    void thereIsNothingToStart(String status, String reason) {
        var clip = clips.in(status, "mara");

        var answer = api.start(clip);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body().required("start").asBoolean()).isFalse();
        assertThat(answer.text("reason")).isEqualTo(reason);
        assertThat(status(clip)).isEqualTo(status);
        assertThat(version(clip)).isEqualTo(5);
    }

    @ParameterizedTest
    @ValueSource(strings = {"00000000-0000-4000-8000-000000000000", "------------------------------------", "1-1-1-1-1"})
    void nobodyKnowsThisClip(String id) {
        var answer = api.internal("POST", "/internal/clips/" + id + "/start", "{\"run\":\"a\",\"more\":1}");

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.text("reason")).isEqualTo("unknown-clip");
        isProblem(api.internal("PUT", "/internal/clips/" + id + "/published", TestClips.published(90)), 404, "not-found");
        isProblem(api.internal("PUT", "/internal/clips/" + id + "/refused", TestClips.refusal("damaged", "x")), 404, "not-found");
    }

    @ParameterizedTest
    @CsvSource({"finishing,6", "uploaded,6", "processing,5"})
    void yesAndTheClipIsInProcessing(String status, int version) {
        var clip = clips.in(status, "tomas");

        var answer = api.start(clip);

        assertThat(answer.body().required("start").asBoolean()).isTrue();
        assertThat(answer.text("owner")).isEqualTo("tomas");
        assertThat(answer.body().required("sizeBytes").asLong()).isEqualTo(12_000_000);
        assertThat(answer.text("uploadedAt")).isNotNull();
        assertThat(answer.body().required("runs").asInt()).isEqualTo(1);
        assertThat(status(clip)).isEqualTo("processing");
        assertThat(version(clip)).isEqualTo(version);
    }

    /** A run asks again whenever an answer got lost. Only a new run is one more. */
    @Test
    void eachRunIsCountedOnce() {
        var clip = clips.in("uploaded", "mara");
        for (int run = 1; run <= 7; run++) {
            for (int again = 0; again < 3; again++) {
                assertThat(api.start(clip, "run-" + run).body().path("runs").asInt()).isEqualTo(run);
            }
        }
        assertThat(api.start(clip, "run-1").body().required("runs").asInt()).as("all of them").isEqualTo(7);
        assertThat(version(clip)).as("the clip has changed once").isEqualTo(6);
        api.refused(clip, TestClips.refusal("gave-up", "x"));
        assertThat(api.start(clip, "run-8").text("reason")).isEqualTo("already-refused");
    }

    @Test
    void runsThatAskAtTheSameMoment() {
        for (int round = 0; round < 10; round++) {
            var clip = clips.in("uploaded", "mara");

            var answers = Together.run(15, i -> api.start(clip, "run-" + i % 5));

            assertThat(answers).allMatch(a -> a.status() == 200);
            for (int run = 0; run < 5; run++) {
                final int count = run + 1;
                assertThat(answers).as("one of them was number %d", count)
                        .anyMatch(a -> a.body().path("runs").asInt() == count);
            }
            assertThat(api.start(clip, "run-0").body().required("runs").asInt()).isEqualTo(5);
            assertThat(version(clip)).isEqualTo(6);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"run\":null}", "{\"run\":\"\"}", "{\"run\":5}", "long"})
    void aRunSaysWhichOneItIs(String body) {
        var clip = clips.in("uploaded", "mara");
        isProblem(api.internal("POST", "/internal/clips/" + clip + "/start",
                body.equals("long") ? "{\"run\":\"" + "x".repeat(101) + "\"}" : body), 400, "invalid-request");
        assertThat(status(clip)).isEqualTo("uploaded");
    }

    /** The process died between the commit and the write to Redis, and the same report comes again. */
    @ParameterizedTest
    @ValueSource(strings = {"published", "refused", "start", "start after published"})
    void theSameAgainRepairsWhatRedisHas(String call) {
        var clip = clips.in("uploaded", "mara");
        var key = "clip:" + clip;
        if (call.equals("start")) {
            jdbc.sql("UPDATE clips SET status = 'finishing' WHERE id = ?").param(clip).update();
            api.clip("mara", clip);
            jdbc.sql("UPDATE clips SET status = 'uploaded', version = version + 1 WHERE id = ?").param(clip).update();
        }
        Runnable report = () -> {
            switch (call) {
                case "published" -> assertThat(api.published(clip, TestClips.published(90)).status()).isEqualTo(204);
                case "refused" -> assertThat(api.refused(clip, TestClips.refusal("damaged", "x")).status()).isEqualTo(204);
                default -> assertThat(api.start(clip).status()).isEqualTo(200);
            }
        };
        if (!call.equals("start")) {
            api.start(clip);
        }
        api.clip("mara", clip);
        var old = redis().commands().hgetall(key);
        if (call.equals("start after published")) {
            api.published(clip, TestClips.published(90));
        } else {
            report.run();
        }
        redis().commands().del(key);
        redis().commands().hset(key, old);                               // as if it never got there

        report.run();

        assertThat(api.clip("mara", clip).facts()).contains("details-from-cache");
        assertThat(api.clip("mara", clip).text("status")).isEqualTo(status(clip));
        assertThat(api.clip("ines", clip).status()).isEqualTo(status(clip).equals("ready") ? 200 : 404);

        redis().commands().hset(key, "version", "99");
        report.run();
        assertThat(redis().commands().hget(key, "version")).as("never over a newer one").isEqualTo("99");
    }

    @Test
    void manyStartsAtOnceAreOneChange() {
        for (int round = 0; round < 10; round++) {
            var clip = clips.in(round % 2 == 0 ? "finishing" : "uploaded", "mara");

            var answers = Together.run(12, i -> api.start(clip));

            assertThat(answers).allMatch(a -> a.status() == 200 && a.body().required("start").asBoolean());
            assertThat(version(clip)).isEqualTo(6);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"opening", "unfinished", "finishing", "uploaded", "refused", "discarded"})
    void onlyAClipInProcessingIsPublished(String status) {
        var clip = clips.in(status, "mara");
        isProblem(api.published(clip, TestClips.published(90)), 409, "clip-not-processing");
        assertThat(status(clip)).isEqualTo(status);
        assertThat(version(clip)).isEqualTo(5);
    }

    @ParameterizedTest
    @CsvSource({"opening,clip-not-processing", "unfinished,clip-not-processing", "finishing,clip-not-processing",
            "uploaded,clip-not-processing", "ready,clip-ready", "discarded,clip-not-processing"})
    void onlyAClipInProcessingIsRefused(String status, String code) {
        var clip = clips.in(status, "mara");
        isProblem(api.refused(clip, TestClips.refusal("damaged", "x")), 409, code);
        assertThat(status(clip)).isEqualTo(status);
    }

    @Test
    void publishedASecondTimeNothingChanges() {
        var clip = clips.in("processing", "mara");
        jdbc.sql("INSERT INTO upload_parts (clip_id, part, etag, bytes) VALUES (?, 1, 'x', 5)").param(clip).update();
        assertThat(api.published(clip, TestClips.published(12)).status()).isEqualTo(204);
        var first = api.clip("mara", clip).body();

        assertThat(api.published(clip, TestClips.published(99)).status()).isEqualTo(204);

        assertThat(api.clip("mara", clip).body()).isEqualTo(first);
        assertThat(first.required("lengthSeconds").asDouble()).isEqualTo(12);
        assertThat(version(clip)).isEqualTo(6);
        assertThat(count("SELECT count(*) FROM upload_parts WHERE clip_id = ?", clip)).as("parts go with it").isZero();
    }

    @Test
    void refusedASecondTimeNothingChanges() {
        var clip = clips.in("processing", "mara");
        assertThat(api.refused(clip, TestClips.refusal("too-long", "This is longer than 10 minutes.")).status()).isEqualTo(204);
        assertThat(api.refused(clip, TestClips.refusal("damaged", "Another")).status()).isEqualTo(204);

        var answer = api.clip("mara", clip);
        Contract.fits("get", "/api/clips/{id}", answer);
        assertThat(answer.text("status")).isEqualTo("refused");
        assertThat(answer.body().at("/refusal/reason").asString()).isEqualTo("too-long");
        assertThat(answer.body().at("/refusal/text").asString()).isEqualTo("This is longer than 10 minutes.");
        assertThat(answer.body().at("/processing/steps")).hasSize(5);
        assertThat(api.clip("ines", clip).status()).isEqualTo(404);
    }

    @Test
    void publishedAndRefusedAtOnceOneOfThemCounts() {
        for (int round = 0; round < 25; round++) {
            var clip = clips.in("processing", "mara");

            var answers = Together.run(6, i -> i % 2 == 0 ? api.published(clip, TestClips.published(90))
                    : api.refused(clip, TestClips.refusal("damaged", "x")));

            boolean ready = status(clip).equals("ready");
            assertThat(version(clip)).isEqualTo(6);
            for (int i = 0; i < answers.size(); i++) {
                assertThat(answers.get(i).status()).as("answer %d, clip %s", i, status(clip))
                        .isEqualTo((i % 2 == 0) == ready ? 204 : 409);
            }
            assertThat(api.clip("mara", clip).text("status")).as("what Redis has").isEqualTo(status(clip));
        }
    }

    /** Gap 3: a clip whose event got lost, or whose run did, isn't forgotten. */
    @Test
    void clipsThatWaitOverAMinuteAreListedTheLongestFirst() {
        var lately = clips.in("uploaded", "mara");
        var waiting = clips.in("uploaded", "mara");
        var longer = clips.in("processing", "tomas");
        clips.age(lately, "50 seconds");
        clips.age(waiting, "61 seconds");
        clips.age(longer, "2 hours");
        var others = List.of("opening", "unfinished", "finishing", "ready", "refused", "discarded").stream()
                .map(status -> clips.in(status, "mara")).toList();
        others.forEach(clip -> clips.age(clip, "2 hours"));

        var answer = api.waiting(null);

        assertThat(answer.status()).isEqualTo(200);
        var listed = answer.body().required("items").valueStream().map(i -> UUID.fromString(i.required("clipId").asString())).toList();
        assertThat(listed).contains(waiting, longer).doesNotContain(lately).doesNotContainAnyElementsOf(others);
        assertThat(listed.indexOf(longer)).isLessThan(listed.indexOf(waiting));
        assertThat(answer.body().required("items").get(0).required("uploadedAt").isString()).isTrue();
    }

    /** Page after page, while the clips of the pages before change: everybody is listed, nobody twice. */
    @Test
    void moreThanAHundredAreWaiting() {
        jdbc.sql("UPDATE clips SET changed_at = now() WHERE status IN ('uploaded', 'processing')").update();
        var all = new ArrayList<UUID>();
        for (int i = 0; i < 203; i++) {
            all.add(clips.in("uploaded", "tomas"));
        }
        jdbc.sql("UPDATE clips SET changed_at = now() - interval '1 hour' WHERE status = 'uploaded' AND maker = 'tomas'"
                + " AND changed_at > now() - interval '1 minute' AND id = ANY (?)")        // all in the same moment
                .param(new SqlArrayValue("uuid", all.toArray())).update();
        try {
            everybodyIsListedOnce(all);
        } finally {
            jdbc.sql("DELETE FROM clips WHERE id = ANY (?)").param(new SqlArrayValue("uuid", all.toArray())).update();
        }
    }

    private void everybodyIsListedOnce(List<UUID> all) {
        var seen = new ArrayList<UUID>();
        String after = null;
        int pages = 0;
        do {
            var page = api.waiting(after);
            assertThat(page.status()).isEqualTo(200);
            var ids = page.body().required("items").valueStream().map(i -> UUID.fromString(i.required("clipId").asString())).toList();
            assertThat(ids).hasSizeLessThanOrEqualTo(100);
            seen.addAll(ids);
            ids.stream().limit(30).forEach(api::start);
            after = page.body().required("next").asString(null);
        } while (after != null && ++pages < 10);

        assertThat(seen).containsExactlyInAnyOrderElementsOf(all);
        isProblem(api.waiting("made-up"), 400, "invalid-request");
    }

    @ParameterizedTest
    @ValueSource(strings = {"../x.m3u8", "/master.m3u8", "a//b", "a/../b", "a%2fb", "a/", ".hidden", "", "a b"})
    void onlyPlainPathsArePublished(String path) {
        var clip = clips.in("processing", "mara");
        var answer = api.published(clip, TestClips.published(90).replace("\"master.m3u8\"", "\"" + path + "\""));
        isProblem(answer, 400, "invalid-request");
        assertThat(answer.body().at("/errors/0/field").asString()).isEqualTo("playlist");
        assertThat(status(clip)).isEqualTo("processing");
    }

    @Test
    void aReportMayHaveMoreThanWeKnowButNotLess() {
        var clip = clips.in("processing", "mara");
        isProblem(api.published(clip, TestClips.published(90).replace("\"sound\": true,", "")), 400, "invalid-request");
        isProblem(api.published(clip, TestClips.published(90).replace("\"720p\"", "\"1080p\"")), 400, "invalid-request");
        isProblem(api.refused(clip, TestClips.refusal("ffmpeg said no", "x")), 400, "invalid-request");

        assertThat(api.published(clip, TestClips.published(90).replace("\"sound\": true,", "\"sound\": true, \"new\": {\"a\": 1},"))
                .status()).isEqualTo(204);
    }

    /** An hour in pieces of 4 s is 900 for each of three qualities. The public API takes no such bodies. */
    @Test
    void theReportOfAnHoursClipFitsIn() {
        var clip = clips.in("processing", "mara");
        var report = (ObjectNode) Api.JSON.readTree(TestClips.published(3600));
        report.required("processing").required("qualities").forEach(quality -> {
            var pieces = ((ObjectNode) quality).putArray("pieces");
            for (int i = 0; i < 900; i++) {
                pieces.addObject().put("state", "done").put("tries", 1);
            }
        });
        assertThat(report.toString().length()).isGreaterThan(64 * 1024);

        assertThat(api.published(clip, report.toString()).status()).isEqualTo(204);

        assertThat(api.clip("mara", clip).body().at("/processing/qualities/2/pieces")).hasSize(900);
        isProblem(api.post("mara", "/api/uploads", report.toString()), 413, "body-too-large");
    }
}
