package com.engineeringwithspringboot.showcase.youtube.video.uploads;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.youtube.video.support.Api;
import com.engineeringwithspringboot.showcase.youtube.video.support.StorageServer;
import com.engineeringwithspringboot.showcase.youtube.video.support.WholeTest;
import java.time.Duration;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Storage is killed, or stands still. What needs it says so in time and changes nothing; the rest goes on. */
@ExtendWith(OutputCaptureExtension.class)
class StorageAwayTest extends WholeTest {

    @Autowired
    Sweeper sweeper;
    private Maker mara;

    @BeforeEach
    void emptyBench() {
        mara = new Maker("mara", api);
        jdbc.sql("UPDATE clips SET status = 'discarded', upload_id = NULL WHERE status IN ('opening', 'unfinished')").update();
    }

    @Test
    void gone(CapturedOutput output) {
        check(StorageServer::whileGone);
        assertThat(output.getAll().split("storage isn't answering \\(", -1)).as("one line when it goes").hasSize(2);
        assertThat(output.getAll().split("storage is back", -1)).as("one when it is back").hasSize(2);
    }

    @Test
    void standingStill() {
        check(StorageServer::whilePaused);
    }

    private void check(Consumer<Runnable> outage) {
        var clip = mara.open(10);
        var etag = mara.send(clip, 1, 10);
        var other = mara.open(10);
        var watched = clips.ready("mara");
        var before = count("SELECT count(*) FROM clips");
        var key = UUID.randomUUID().toString();

        outage.accept(() -> {
            isProblem(inTime(() -> api.post("mara", "/api/uploads", Maker.file("New", 10), key)), 503, "storage-unavailable");
            assertThat(count("SELECT count(*) FROM clips")).as("nothing was created").isEqualTo(before);
            isProblem(inTime(() -> mara.state(clip)), 503, "storage-unavailable");
            isProblem(inTime(() -> mara.report(clip, 1, etag)), 503, "storage-unavailable");
            isProblem(inTime(() -> mara.finish(clip)), 503, "storage-unavailable");
            assertThat(status(clip)).as("nothing was changed").isEqualTo("unfinished");

            assertThat(mara.addresses(clip, Maker.FINGERPRINT, 1).status()).isEqualTo(200);
            assertThat(mara.discard(other).status()).isEqualTo(204);
            assertThat(api.get("ines", "/api/shelf").status()).isEqualTo(200);
            assertThat(api.get("ines", "/api/clips/" + watched + "/watch").status()).isEqualTo(200);
            sweeper.sweep();                                             // gives up quietly
        });

        await().atMost(Duration.ofSeconds(20)).until(() -> mara.state(clip).status() == 200);
        assertThat(mara.finish(clip).text("status")).isEqualTo("uploaded");
        assertThat(api.post("mara", "/api/uploads", Maker.file("Another", 10), key).status()).as("the key is free").isEqualTo(201);
        sweeper.sweep();
        assertThat(StorageServer.hasOpenUpload(other)).as("its parts go now").isFalse();
    }

    /** The contract's own limit, 8 s; the gateway waits 10. */
    private static Api.Reply inTime(Supplier<Api.Reply> request) {
        long started = System.nanoTime();
        var answer = request.get();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(8));
        return answer;
    }
}
