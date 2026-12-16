package com.engineeringwithspringboot.ml.harmfulcontent.serving;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.ml.harmfulcontent.HarmfulContentTest;
import com.engineeringwithspringboot.ml.harmfulcontent.serving.Moderation.Action;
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
        store.markScorePending(c.post());   // a milestone's score that failed after the counters moved

        var d = moderation.activity(c.post(), c.uploadedAt() + 60, 0, 0, 0, SERVED);

        assertThat(d.action()).isIn(Action.KEPT, Action.REMOVED);
        assertThat(store.post(c.post()).requests()).isEqualTo(2);
        assertThat(store.post(c.post()).pendingScore()).isFalse();
    }

    @Test
    void negativeCountsAreRejectedBeforeAnythingIsWritten() {
        moderation.upload(c.post(), c.creator().id(), c.uploadedAt(), c.text(), c.image(), SERVED);

        assertThatThrownBy(() -> moderation.activity(c.post(), c.uploadedAt() + 60, -1, 0, 0, SERVED))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(store.post(c.post()).views()).isZero();
    }
}
