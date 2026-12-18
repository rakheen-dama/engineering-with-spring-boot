package com.engineeringwithspringboot.showcase.youtube.video.uploads;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.youtube.video.support.Api;
import com.engineeringwithspringboot.showcase.youtube.video.support.StorageServer;
import com.engineeringwithspringboot.showcase.youtube.video.support.Together;
import com.engineeringwithspringboot.showcase.youtube.video.support.WholeTest;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Two things at once to one upload. However it goes, what storage has and what the row says agree in the end. */
class UploadRacesTest extends WholeTest {

    private static final int ROUNDS = 12;

    @Autowired
    Sweeper sweeper;
    private Maker tomas;

    @BeforeEach
    void emptyBench() {
        tomas = new Maker("tomas", api);
        jdbc.sql("UPDATE clips SET status = 'discarded', upload_id = NULL WHERE status IN ('opening', 'unfinished')").update();
    }

    private UUID sent() {
        var clip = tomas.open(1000);
        tomas.send(clip, 1, 1000);
        return clip;
    }

    @Test
    void finishedSeveralTimesAtOnce() {
        for (int round = 0; round < ROUNDS; round++) {
            var clip = sent();

            var answers = Together.run(8, i -> tomas.finish(clip));

            assertThat(answers).allSatisfy(a -> {
                assertThat(a.status()).as("%s", a.body()).isEqualTo(202);
                assertThat(a.text("status")).isIn("finishing", "uploaded");
            });
            assertThat(status(clip)).isEqualTo("uploaded");
            assertThat(version(clip)).as("opened, finishing, uploaded").isEqualTo(3);
            assertThat(StorageServer.fileSize(clip)).isEqualTo(1000);
        }
    }

    @Test
    void finishedAndDiscardedAtOnce() {
        for (int round = 0; round < ROUNDS; round++) {
            var clip = sent();

            var answers = Together.run(6, i -> i % 2 == 0 ? tomas.finish(clip) : tomas.discard(clip));

            boolean finished = status(clip).equals("uploaded");
            for (int i = 0; i < answers.size(); i++) {
                int expected = i % 2 == 0 ? finished ? 202 : 404 : finished ? 409 : 204;
                assertThat(answers.get(i).status()).as("answer %d, clip %s", i, status(clip)).isEqualTo(expected);
            }
            sweeper.sweep();
            assertThat(status(clip)).isEqualTo(finished ? "uploaded" : "discarded");
            assertThat(StorageServer.fileSize(clip)).isEqualTo(finished ? 1000 : -1);
            assertThat(StorageServer.hasOpenUpload(clip)).isFalse();
        }
    }

    /** An upload a day old, finished while two instances sweep: it is a clip, or it is gone, nothing in between. */
    @Test
    void finishedWhileItIsGivenUp() {
        for (int round = 0; round < ROUNDS; round++) {
            var clip = sent();
            clips.age(clip, "25 hours");

            var answer = Together.<Api.Reply>run(3, i -> {
                if (i == 0) {
                    return tomas.finish(clip);
                }
                sweeper.sweep();
                return null;
            }).getFirst();

            sweeper.sweep();
            if (answer.status() == 202) {
                assertThat(status(clip)).isEqualTo("uploaded");
                assertThat(StorageServer.fileSize(clip)).isEqualTo(1000);
            } else {
                isProblem(answer, 404, "not-found");
                assertThat(status(clip)).isEqualTo("discarded");
                assertThat(StorageServer.fileSize(clip)).isEqualTo(-1);
            }
            assertThat(StorageServer.hasOpenUpload(clip)).isFalse();
        }
    }

    /** The process that was finishing it died. Two instances look after it at once. */
    @Test
    void sweptTwiceAtOnceItIsFinishedOnce() {
        for (int round = 0; round < ROUNDS; round++) {
            var clip = sent();
            jdbc.sql("UPDATE clips SET status = 'finishing', changed_at = now() - interval '2 minutes' WHERE id = ?")
                    .param(clip).update();

            Together.run(4, i -> {
                sweeper.sweep();
                return null;
            });

            assertThat(status(clip)).isEqualTo("uploaded");
            assertThat(version(clip)).isEqualTo(2);
            assertThat(StorageServer.fileSize(clip)).isEqualTo(1000);
        }
    }

    @Test
    void aPartReportedWhileItIsDiscarded() {
        for (int round = 0; round < ROUNDS; round++) {
            var clip = tomas.open(1000);
            var etag = tomas.send(clip, 1, 1000);

            var answers = Together.run(2, i -> i == 0 ? tomas.report(clip, 1, etag) : tomas.discard(clip));

            assertThat(answers.get(0).status()).isIn(200, 404);
            assertThat(answers.get(1).status()).isEqualTo(204);
            assertThat(status(clip)).isEqualTo("discarded");
        }
    }
}
