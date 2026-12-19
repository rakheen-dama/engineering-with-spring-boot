package com.engineeringwithspringboot.showcase.youtube.video.uploads;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.youtube.video.support.StorageServer;
import com.engineeringwithspringboot.showcase.youtube.video.support.WholeTest;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** What was left half done, and when it is given up. */
class SweeperTest extends WholeTest {

    @Autowired
    Sweeper sweeper;
    private Maker mara;

    @BeforeEach
    void emptyBench() {
        mara = new Maker("mara", api);
        jdbc.sql("UPDATE clips SET status = 'discarded', upload_id = NULL WHERE status IN ('opening', 'unfinished')").update();
    }

    private void finishing(UUID clip, String since) {
        jdbc.sql("UPDATE clips SET status = 'finishing', changed_at = now() - cast(? AS interval) WHERE id = ?")
                .params(since, clip).update();
    }

    /** Storage did it, and the answer never came. */
    @Test
    void theFileIsThereSoItIsUploaded() {
        var clip = mara.open(10);
        mara.send(clip, 1, 10);
        mara.finish(clip);
        finishing(clip, "11 seconds");

        sweeper.sweep();

        assertThat(status(clip)).isEqualTo("uploaded");
        assertThat(api.clip("mara", clip).text("status")).isEqualTo("uploaded");
    }

    /** The process died before it told storage. */
    @Test
    void onlyThePartsAreThereSoStorageIsAskedAgain() {
        var clip = mara.open(10);
        mara.send(clip, 1, 10);
        finishing(clip, "11 seconds");

        sweeper.sweep();

        assertThat(status(clip)).isEqualTo("uploaded");
        assertThat(StorageServer.fileSize(clip)).isEqualTo(10);
    }

    @Test
    void somebodyIsStillAtIt() {
        var clip = mara.open(10);
        mara.send(clip, 1, 10);
        finishing(clip, "5 seconds");

        sweeper.sweep();

        assertThat(status(clip)).isEqualTo("finishing");
        assertThat(StorageServer.fileSize(clip)).isEqualTo(-1);
    }

    @Test
    void storageHasNothingOfItSoItIsDiscardedButNotAtOnce() {
        var clip = clips.in("finishing", "mara");
        clips.age(clip, "30 seconds");
        sweeper.sweep();
        assertThat(status(clip)).as("storage may be at it").isEqualTo("finishing");

        clips.age(clip, "31 seconds");
        sweeper.sweep();

        assertThat(status(clip)).isEqualTo("discarded");
        isProblem(api.clip("mara", clip), 404, "not-found");
    }

    @Test
    void anUploadWithoutASignOfLifeForADayIsDiscardedWithItsParts() {
        var alive = mara.open(10);
        var silent = mara.open(10);
        var forgotten = mara.open(10);
        mara.send(silent, 1, 10);
        clips.age(alive, "25 hours");
        clips.age(silent, "23 hours");
        clips.age(forgotten, "25 hours");
        mara.state(alive);                                               // somebody looks at it

        sweeper.sweep();

        assertThat(status(alive)).isEqualTo("unfinished");
        assertThat(status(silent)).isEqualTo("unfinished");
        assertThat(status(forgotten)).isEqualTo("discarded");
        assertThat(StorageServer.hasOpenUpload(forgotten)).isFalse();
        assertThat(StorageServer.hasOpenUpload(silent)).isTrue();

        mara.discard(silent);
        sweeper.sweep();
        assertThat(StorageServer.hasOpenUpload(silent)).as("its parts go with the next sweep").isFalse();
        assertThat(count("SELECT count(*) FROM clips WHERE id = ? AND upload_id IS NULL", silent)).isOne();

        clips.age(silent, "29 days");
        clips.age(forgotten, "31 days");
        sweeper.sweep();
        assertThat(status(silent)).isEqualTo("discarded");
        assertThat(status(forgotten)).isEqualTo("gone");
    }

    /** Gap 10, the other half: the process died between the row and storage's upload. */
    @Test
    void aRowWhoseUploadWasNeverOpenedIsShownNowhereAndGoesAfterAMinute() {
        var clip = clips.in("opening", "mara");
        isProblem(api.clip("mara", clip), 404, "not-found");
        isProblem(mara.state(clip), 404, "not-found");
        isProblem(mara.discard(clip), 404, "not-found");
        assertThat(mara.onTheBench(clip)).isNull();
        assertThat(api.get("mara", "/api/uploads").body().required("items")).isEmpty();
        clips.age(clip, "50 seconds");
        sweeper.sweep();
        assertThat(status(clip)).isEqualTo("opening");

        clips.age(clip, "11 seconds");
        sweeper.sweep();

        assertThat(status(clip)).isEqualTo("gone");
    }
}
