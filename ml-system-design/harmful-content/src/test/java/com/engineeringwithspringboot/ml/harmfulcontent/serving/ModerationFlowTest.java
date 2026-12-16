package com.engineeringwithspringboot.ml.harmfulcontent.serving;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.ml.harmfulcontent.HarmfulContentTest;
import com.engineeringwithspringboot.ml.harmfulcontent.serving.Moderation.Action;
import com.engineeringwithspringboot.ml.harmfulcontent.store.Creator;
import com.engineeringwithspringboot.ml.harmfulcontent.store.OnlineStore;
import com.engineeringwithspringboot.ml.harmfulcontent.support.Golden;
import io.lettuce.core.api.sync.RedisCommands;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The moderation flow's edges: a score that failed is completed by the next request; bad input is rejected. */
@HarmfulContentTest
class ModerationFlowTest {

    static final Options SERVED = Options.of(null, null, null, null);

    @Autowired Moderation moderation;
    @Autowired OnlineStore store;
    @Autowired RedisCommands<String, String> redis;

    Golden.Case c;

    @BeforeEach
    void emptyStore() throws Exception {
        redis.flushall();
        c = Golden.load().cases().getFirst();
        moderation.registerCreator(c.creator());
    }

    @Test
    void reUploadingCompletesAnUploadScoreThatFailed() {
        // The post was stored with its score due, then the process died before scoring.
        store.uploadPost(c.post(), c.creator().id(), c.uploadedAt(), c.text(), c.image(), true);

        var d = moderation.upload(c.post(), c.creator().id(), c.uploadedAt(), c.text(), c.image(), SERVED);

        assertThat(d.action()).isIn(Action.KEPT, Action.REMOVED);
        assertThat(store.post(c.post()).requests()).isEqualTo(1);
        assertThat(store.post(c.post()).pendingScore()).isFalse();
    }

    @Test
    void aScoredPostCannotBeUploadedAgain() {
        moderation.upload(c.post(), c.creator().id(), c.uploadedAt(), c.text(), c.image(), SERVED);

        assertThatThrownBy(() -> moderation.upload(c.post(), c.creator().id(), c.uploadedAt(), c.text(), c.image(),
                SERVED)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("exists");
        assertThat(store.post(c.post()).requests()).isEqualTo(1);
    }

    @Test
    void anActivityUpdateCompletesAScoreThatFailed() {
        moderation.upload(c.post(), c.creator().id(), c.uploadedAt(), c.text(), c.image(), SERVED);
        scoreBecomesDue();   // a milestone's score that failed after the counters moved

        var d = moderation.activity(c.post(), c.uploadedAt() + 60, 0, 0, 0, SERVED);

        assertThat(d.action()).isIn(Action.KEPT, Action.REMOVED);
        assertThat(store.post(c.post()).requests()).isEqualTo(2);
        assertThat(store.post(c.post()).pendingScore()).isFalse();
    }

    @Test
    void aScoreThatFinishesLateDoesNotHideOneThatBecameDueWhileItRan() {
        moderation.upload(c.post(), c.creator().id(), c.uploadedAt(), c.text(), c.image(), SERVED);
        scoreBecomesDue();
        long first = store.post(c.post()).scoresDue();   // request A starts scoring
        scoreBecomesDue();                                // request B makes another score due, then fails
        store.recordScore(c.post(), first, true, false, null);   // A finishes

        assertThat(store.post(c.post()).pendingScore()).as("B's score is still owed").isTrue();
        var d = moderation.activity(c.post(), c.uploadedAt() + 60, 0, 0, 0, SERVED);
        assertThat(d.action()).isIn(Action.KEPT, Action.REMOVED);
        assertThat(store.post(c.post()).pendingScore()).isFalse();
    }

    @Test
    void activityAndTheScoreItMakesDueAreOneWriteOnTheCountersTheyWereDecidedOn() {
        moderation.upload(c.post(), c.creator().id(), c.uploadedAt(), c.text(), c.image(), SERVED);
        OnlineStore.Counters stale = store.counters(c.post());
        store.addActivity(c.post(), stale, 5, 0, 0, false);          // another update lands first

        var r = store.addActivity(c.post(), stale, 10, 0, 0, true);
        assertThat(r.applied()).isEqualTo(OnlineStore.Applied.CHANGED_MEANWHILE);
        assertThat(store.post(c.post()).views()).isEqualTo(5);
        assertThat(store.post(c.post()).pendingScore()).isFalse();

        r = store.addActivity(c.post(), store.counters(c.post()), 10, 0, 0, true);
        assertThat(r.applied()).isEqualTo(OnlineStore.Applied.ADDED);
        assertThat(r.pendingScore()).isTrue();
        assertThat(store.post(c.post()).views()).isEqualTo(15);
    }

    /** A score becomes due and its scoring never records (the model threw, the process died). */
    void scoreBecomesDue() {
        redis.hincrby("hc:post:" + c.post(), "due", 1);
    }

    @Test
    void reUploadingDoesNotStandInForALaterActivityScoreThatFailed() {
        moderation.upload(c.post(), c.creator().id(), c.uploadedAt(), c.text(), c.image(), SERVED);
        scoreBecomesDue();   // an activity-time score failed: the next activity update completes it, at its time

        assertThatThrownBy(() -> moderation.upload(c.post(), c.creator().id(), c.uploadedAt(), c.text(), c.image(),
                SERVED)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("exists");
        assertThat(store.post(c.post()).requests()).isEqualTo(1);
    }

    @Test
    void vectorsOfTheWrongWidthAreRejectedBeforeAnythingIsStored() {
        var shortGraph = new Creator("c-short", 10, 0, new float[3]);
        assertThatThrownBy(() -> moderation.registerCreator(shortGraph))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("graphEmbedding");
        assertThat(redis.exists("hc:creator:c-short")).isZero();

        assertThatThrownBy(() -> moderation.upload("p-short", c.creator().id(), c.uploadedAt(), new float[5], c.image(),
                SERVED)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("text");
        assertThatThrownBy(() -> moderation.upload("p-short", c.creator().id(), c.uploadedAt(), c.text(), null,
                SERVED)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("image");
        assertThat(redis.exists("hc:post:p-short")).isZero();
    }

    @Test
    void negativeCountsAreRejectedBeforeAnythingIsWritten() {
        moderation.upload(c.post(), c.creator().id(), c.uploadedAt(), c.text(), c.image(), SERVED);

        assertThatThrownBy(() -> moderation.activity(c.post(), c.uploadedAt() + 60, -1, 0, 0, SERVED))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(store.post(c.post()).views()).isZero();
    }
}
