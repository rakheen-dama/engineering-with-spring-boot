package com.engineeringwithspringboot.showcase.youtube.video.uploads;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.youtube.video.support.Api;
import com.engineeringwithspringboot.showcase.youtube.video.support.SlowStorage;
import com.engineeringwithspringboot.showcase.youtube.video.support.StorageServer;
import com.engineeringwithspringboot.showcase.youtube.video.support.Together;
import com.engineeringwithspringboot.showcase.youtube.video.support.WholeTest;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.function.IntFunction;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Storage takes its time. Gap 11, the other half: the gateway waits 10 s, and a large file may take minutes. */
@DirtiesContext
class SlowFinishTest extends WholeTest {

    private static final SlowStorage STORAGE = new SlowStorage();

    @DynamicPropertySource
    static void slowStorage(DynamicPropertyRegistry registry) {
        registry.add("video.storage.endpoint", STORAGE::url);
    }

    @AfterAll
    static void close() throws IOException {
        STORAGE.close();
    }

    @Autowired
    Sweeper sweeper;

    @Test
    void theAnswerComesInTimeAndTheSweepSeesItThrough() {
        jdbc.sql("UPDATE clips SET status = 'discarded', upload_id = NULL WHERE status IN ('opening', 'unfinished')").update();
        var mara = new Maker("mara", api);
        var clip = mara.open(10);
        mara.send(clip, 1, 10);
        STORAGE.hold("uploadId=");
        try {
            long started = System.nanoTime();
            var answer = mara.finish(clip);

            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(10));
            assertThat(STORAGE.held()).as("storage was told once").isEqualTo(1);
            assertThat(answer.status()).isEqualTo(202);
            assertThat(answer.text("status")).isEqualTo("finishing");
            assertThat(answer.facts()).containsExactly("straight-to-storage", "finishing");
            assertThat(mara.finish(clip).text("status")).as("asked again").isEqualTo("finishing");
            isProblem(mara.discard(clip), 409, "upload-finished");
        } finally {
            STORAGE.letGo();
        }
        clips.age(clip, "11 seconds");

        sweeper.sweep();

        assertThat(status(clip)).isEqualTo("uploaded");
        assertThat(StorageServer.fileSize(clip)).isEqualTo(10);
        assertThat(StorageServer.hasOpenUpload(clip)).isFalse();
    }

    /** The same request again while the first is still opening the upload: never half an upload, and none too many. */
    @Test
    void announcedAgainWhileStorageIsStillOpeningIt() {
        jdbc.sql("UPDATE clips SET status = 'discarded', upload_id = NULL WHERE status IN ('opening', 'unfinished')").update();
        var key = UUID.randomUUID().toString();
        IntFunction<Api.Reply> announce = i -> api.post("mara", "/api/uploads", Maker.file("Slow", 10), key);
        STORAGE.hold("uploads");
        List<Future<Api.Reply>> first;
        try {
            first = Together.start(1, announce);
            await().atMost(Duration.ofSeconds(10)).until(() -> STORAGE.held() > 0);

            isProblem(announce.apply(0), 503, "busy");

            assertThat(count("SELECT count(*) FROM clips WHERE maker = 'mara' AND status = 'opening'")).isEqualTo(1);
        } finally {
            STORAGE.letGo();
        }
        var opened = Together.results(first).getFirst();
        assertThat(opened.status()).isEqualTo(201);
        assertThat(announce.apply(0).text("clipId")).isEqualTo(opened.text("clipId"));
    }

    /** Opening isn't repeatable: storage would open a second one, and nobody would know the first. The page asks again. */
    @Test
    void openedOnceAlsoWhenTheAnswerGetsLost() {
        jdbc.sql("UPDATE clips SET status = 'discarded', upload_id = NULL WHERE status IN ('opening', 'unfinished')").update();
        sweeper.sweep();
        var key = UUID.randomUUID().toString();
        int before = StorageServer.openUploads();
        STORAGE.loseAnswer("uploads");

        var answer = api.post("mara", "/api/uploads", Maker.file("Lost", 10), key);

        assertThat(StorageServer.openUploads()).as("uploads opened by one request").isEqualTo(before + 1);
        isProblem(answer, 503, "storage-unavailable");
        assertThat(api.post("mara", "/api/uploads", Maker.file("Lost", 10), key).status()).isEqualTo(201);
    }
}
