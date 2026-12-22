package com.engineeringwithspringboot.showcase.strava.leaderboard.efforts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.strava.leaderboard.efforts.ActivityEvent.Unreadable;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Api;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Contract;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The contract's example, and what can never be applied: it is skipped, not tried for ever. */
class ActivityEventTest {

    private static final String EXAMPLE = Contract.example("activity-event");

    @Test
    void theExampleOfTheContract() {
        var effort = ActivityEvent.read(Api.JSON, EXAMPLE).effort();
        assertThat(effort.day()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(effort.counts()).isTrue();
        assertThat(effort.metres()).isEqualTo(479);
        assertThat(ActivityEvent.read(Api.JSON, EXAMPLE.replace("COMPLETE", "DELETED")).effort().counts()).isFalse();
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
            "ada"                    ; "a|b"
            "GB"                     ; "world"
            "RIDE"                   ; "SWIM"
            "COMPLETE"               ; "RECORDING"
            "2026-12-01T07:01:20Z"   ; "+99999-12-01T07:01:20Z"
            "2026-12-01T07:01:20Z"   ; "yesterday"
            479                      ; -1
            479                      ; null
            "version": 1             ; "version": 0
            """)
    void unreadable(String right, String wrong) {
        var event = EXAMPLE.replace(right, wrong);
        assertThat(event).isNotEqualTo(EXAMPLE);
        assertThatThrownBy(() -> ActivityEvent.read(Api.JSON, event)).isInstanceOf(Unreadable.class);
        assertThatThrownBy(() -> ActivityEvent.read(Api.JSON, null)).isInstanceOf(Unreadable.class);
    }
}
