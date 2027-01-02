package com.engineeringwithspringboot.showcase.instagram.post.drafts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.instagram.post.support.Api;
import com.engineeringwithspringboot.showcase.instagram.post.support.Person;
import com.engineeringwithspringboot.showcase.instagram.post.support.StorageServer;
import com.engineeringwithspringboot.showcase.instagram.post.support.Together;
import java.time.Duration;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** "That was all of it", when it is said twice, when storage takes its time, and when this service dies in the middle. */
class FinishingTest extends LaterTest {

    @AfterEach
    void letGo() {
        STORAGE.letGo();
    }

    @Test
    void twiceAtOnceIsOnce() {
        var draft = ben.sent();
        STORAGE.hold("uploadId=");
        var both = Together.start(2, i -> ben.finish(draft));
        await().atMost(Duration.ofSeconds(5)).until(() -> STORAGE.held() > 1 || STORAGE.held() == 1 && both.stream().anyMatch(Future::isDone));
        assertThat(STORAGE.held()).as("storage was told once").isEqualTo(1);
        STORAGE.letGo();
        var answers = Together.results(both);
        assertThat(answers).extracting(Api.Reply::status).containsOnly(202);
        assertThat(answers).extracting(answer -> answer.text("status")).containsExactlyInAnyOrder("finishing", "uploaded");
        assertThat(status(draft)).isEqualTo("uploaded");
        assertThat(row(draft).get("version").n()).as("opened, finishing, uploaded").isEqualTo("4");
        assertThat(ben.finish(draft).text("status")).isEqualTo("uploaded");
    }

    /** Storage's event comes before its answer: the run is quicker, and nothing takes the draft back. */
    @Test
    void aRunThatIsQuicker() {
        var draft = ben.sent();
        STORAGE.hold("uploadId=");
        var finish = Together.start(1, i -> ben.finish(draft));
        await().atMost(Duration.ofSeconds(5)).until(() -> STORAGE.held() == 1);
        assertThat(ben.start(draft, "run-1").body().required("start").asBoolean()).isTrue();
        STORAGE.letGo();
        assertThat(Together.results(finish).getFirst().text("status")).isEqualTo("processing");
        assertThat(status(draft)).isEqualTo("processing");
    }

    @Test
    void storageTakesLongerThanTheAnswerMay() {
        var draft = ben.sent();
        STORAGE.hold("uploadId=");
        var began = System.nanoTime();
        var answer = ben.finish(draft);
        assertThat(Duration.ofNanos(System.nanoTime() - began)).isBetween(Duration.ofSeconds(6), Duration.ofSeconds(9));
        assertThat(answer.status()).isEqualTo(202);
        assertThat(answer.text("status")).isEqualTo("finishing");
        STORAGE.letGo();
        laterSweep();
        assertThat(status(draft)).isEqualTo("uploaded");
    }

    /** Killed between the draft's move and storage. */
    @Test
    void thisServiceDiesBeforeStorageIsTold() {
        var draft = ben.sent();
        assertThat(drafts.finishing(draft)).isPresent();
        assertThat(StorageServer.fileSize(draft)).isEqualTo(-1);
        assertThat(ben.finish(draft).text("status")).as("said again, it is said how it stands").isEqualTo("finishing");
        laterSweep();
        assertThat(status(draft)).isEqualTo("uploaded");
        assertThat(StorageServer.fileSize(draft)).isEqualTo(1000);
    }

    /** Killed between storage's answer and the draft's move. */
    @Test
    void thisServiceDiesAfterStorageHasDoneIt() {
        var draft = ben.sent();
        var upload = drafts.finishing(draft).orElseThrow().uploadId();
        assertThat(storage.finish(draft, upload, storage.parts(draft, upload).orElseThrow(), Duration.ofSeconds(10))).isTrue();
        assertThat(status(draft)).isEqualTo("finishing");
        laterSweep();
        assertThat(status(draft)).isEqualTo("uploaded");
        assertThat(StorageServer.fileSize(draft)).isEqualTo(1000);
    }

    @Test
    void storagesAnswerGetsLost() {
        var draft = ben.sent();
        STORAGE.loseAnswer("uploadId=");
        assertThat(ben.finish(draft).status()).isEqualTo(202);
        laterSweep();
        assertThat(status(draft)).isEqualTo("uploaded");
        assertThat(StorageServer.fileSize(draft)).isEqualTo(1000);
    }

    @Test
    void storageIsAwayBeforeAnythingIsSaid() {
        var draft = ben.sent();
        StorageServer.whilePaused(() -> {
            isProblem(ben.finish(draft), 503, "storage-unavailable");
            isProblem(ben.upload(draft), 503, "storage-unavailable");
            isProblem(ben.report(draft, 1, "x"), 503, "storage-unavailable");
            assertThat(ben.addresses(draft, Person.FINGERPRINT, 1).status()).as("needs no storage").isEqualTo(200);
        });
        assertThat(status(draft)).isEqualTo("uploading");
        assertThat(ben.finish(draft).text("status")).isEqualTo("uploaded");
    }

    private void laterSweep() {
        clock.move(Duration.ofSeconds(11));
        sweep.sweep();
    }
}
