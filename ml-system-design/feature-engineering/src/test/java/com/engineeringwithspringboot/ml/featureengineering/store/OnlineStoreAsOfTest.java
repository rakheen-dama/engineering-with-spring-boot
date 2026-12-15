package com.engineeringwithspringboot.ml.featureengineering.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.engineeringwithspringboot.ml.featureengineering.FeatureEngineeringTest;
import com.engineeringwithspringboot.ml.featureengineering.serving.DailyBatchSource;
import com.engineeringwithspringboot.ml.featureengineering.web.FeatureEndpoints;
import io.lettuce.core.api.sync.RedisCommands;
import java.util.NoSuchElementException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Reads as of a T in the past, and records the store can't read. */
@FeatureEngineeringTest
class OnlineStoreAsOfTest {

    static final long T0 = 1_800_000_000L;
    static final long HALF_LIFE = 600;   // features.yaml: reports_decayed

    @Autowired OnlineStore store;
    @Autowired DailyBatchSource dailyBatch;
    @Autowired FeatureEndpoints endpoints;
    @Autowired RedisCommands<String, String> redis;

    @BeforeEach
    void empty() {
        redis.flushall();
        store.registerCreator("c", 10, T0 - 86_400, "d");
        store.uploadPost("p", "c", T0, 0.3);
    }

    @Test
    void aDecayedCountBeforeTheCountersLastUpdateHoldsOnlyEarlierEvents() {
        store.recordEvent("p", "report", T0 + 100, "r1");
        store.recordEvent("p", "report", T0 + 700, "r2");
        store.recordEvent("p", "report", T0 + 1_300, "r3");

        long at = T0 + 1_000;   // after r1 and r2, before r3 (the counter's last update)
        double expected = Math.pow(2, -(at - (T0 + 100)) / (double) HALF_LIFE) + Math.pow(2, -(at - (T0 + 700)) / (double) HALF_LIFE);
        assertThat(store.read("p", at).get("reports_decayed")).isCloseTo(expected, within(1e-12));
        assertThat(store.read("p", T0 + 1_300).get("reports_decayed"))
                .as("at the last update, the counter itself")
                .isCloseTo(expected * Math.pow(2, -300 / (double) HALF_LIFE) + 1, within(1e-12));
    }

    @Test
    void accountsPerDeviceAreCountedAsOfT() {
        store.registerCreator("later", 0, T0 + 5_000, "d");
        assertThat(store.read("p", T0 + 1_000).get("device_creators")).isEqualTo(1.0);
        assertThat(store.read("p", T0 + 5_000).get("device_creators")).isEqualTo(2.0);
    }

    @Test
    void aPostWhoseCreatorWasNeverRegisteredIsNamedInTheError() {
        store.uploadPost("orphan", "ghost", T0, 0.3);
        assertThatThrownBy(() -> store.read("orphan", T0 + 10))
                .isInstanceOf(NoSuchElementException.class).hasMessageContaining("ghost").hasMessageContaining("orphan");
    }

    @Test
    void aDecisionRecordedBeforeRegistrationDoesNotMakeACreator() {
        store.recordDecision("ghost", true);   // counters only: no created_at, followers or device
        store.uploadPost("orphan", "ghost", T0, 0.3);
        assertThatThrownBy(() -> store.read("orphan", T0 + 10))
                .isInstanceOf(NoSuchElementException.class).hasMessageContaining("ghost");
    }

    @Test
    void theNightlyBatchSkipsABadPostAndSnapshotsTheRest() {
        store.uploadPost("orphan", "ghost", T0, 0.3);
        assertThat(dailyBatch.run(T0 + 3_600)).as("posts snapshotted").isEqualTo(1);
        assertThat(redis.exists("fe:snapshot:p")).isEqualTo(1L);
        assertThat(redis.exists("fe:snapshot:orphan")).isZero();
    }

    @Test
    void missingRequiredFieldsAreBadRequestsNotServerErrors() {
        assertThatThrownBy(() -> endpoints.creator(new FeatureEndpoints.CreatorIn("c2", 1, T0, null)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("device");
        assertThatThrownBy(() -> endpoints.post(new FeatureEndpoints.PostIn(null, "c", T0, 0.3)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("id");
        assertThatThrownBy(() -> endpoints.event("p", new FeatureEndpoints.EventIn(null, T0)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("kind");
    }
}
