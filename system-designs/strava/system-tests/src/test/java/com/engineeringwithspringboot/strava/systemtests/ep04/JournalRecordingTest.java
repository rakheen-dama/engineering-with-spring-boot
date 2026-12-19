package com.engineeringwithspringboot.strava.systemtests.ep04;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.phone.Course;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** The phone has its own copy, in memory and in a file that is at most ten seconds behind. */
class JournalRecordingTest extends RecordingContract {

    @Override
    String recording() {
        return "journal";
    }

    @Override
    String sync() {
        return "idempotent";
    }

    /** Finished in a valley, dead before it was back in the world: the run waits in the journal. */
    @Test
    void aFinishedRunSurvivesUntilThereIsANetwork() throws IOException {
        api.athlete("cal", "ZA");
        var run = Course.run(3).points(121, EVERY_5_SECONDS, start());
        var phone = phone("cal");
        phone.online(false);
        phone.start("RUN", false, start());
        run.forEach(phone::gps);
        phone.stop(run.getLast().at());
        assertThat(phone.sync()).as("saved without a network").isFalse();
        phone.die();
        phone.reopen();
        phone.online(true);
        assertThat(phone.sync()).as("saved with one").isTrue();

        assertThat(savedRoute("cal")).isEqualTo(run);
        assertThat(journals("cal")).as("the phone's copy, once the server has it").isEmpty();
    }

    /** Power went in the middle of a write: the journal's last line is half there. */
    @Test
    void aHalfWrittenLineIsDropped() throws IOException {
        api.athlete("dee", "ZA");
        var run = Course.run(4).points(121, EVERY_5_SECONDS, start());
        var phone = phone("dee");
        phone.start("RUN", false, start());
        run.subList(0, 61).forEach(phone::gps);                       // the 61st, at 5:00, has just been written
        phone.die();
        var journal = journals("dee").getFirst();
        var whole = Files.readString(journal);
        Files.writeString(journal, whole.substring(0, whole.length() - 9));
        phone.reopen();
        run.subList(61, 120).forEach(phone::gps);                     // the last of these has just been written
        phone.die();                                                   // and again, so the repaired file is read too
        phone.reopen();
        phone.gps(run.getLast());
        phone.stop(run.getLast().at());
        assertThat(phone.sync()).isTrue();

        var expected = new java.util.ArrayList<>(run);
        expected.remove(60);
        assertThat(savedRoute("dee")).as("all but the point in the torn line").isEqualTo(expected);
    }

    @Test
    void aDamagedJournalDoesNotKeepTheAppFromOpening() throws IOException {
        Files.writeString(system.phoneStorage().resolve("eli~x.journal"), "A not-an-id eli RUN false\n");
        assertThat(phone("eli").current()).isEmpty();
        assertThat(system.phoneStorage().resolve("eli~x.journal.damaged")).exists();
    }

    private java.util.List<Path> journals(String athlete) throws IOException {
        try (var files = Files.list(system.phoneStorage())) {
            return files.filter(f -> f.getFileName().toString().startsWith(athlete + "~")).toList();
        }
    }
}
