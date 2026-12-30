package com.engineeringwithspringboot.uber.systemtests.ep07b;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.uber.city.phone.Phone.Behaviour;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Whoever let an offer run out is left alone for two minutes, or until they show that they are there. */
class RestTest extends SameSilenceContract {

    @Override
    String noAnswer() {
        return "rest";
    }

    /** Saying no is an answer. */
    @Test
    void whoDeclinesIsAskedAgainAtOnce() {
        var place = CENTRE.plus(50_000, 0);
        var dee = driver("dee", place).behaves(Behaviour.BY_HAND);
        api.ride("ada", place);
        eventually("Dee is asked", () -> dee.offers().size(), 1);
        assertThat(dee.answer(dee.offers().getFirst(), false)).isEqualTo(204);
        api.ride("ben", place);
        eventually("and by the next rider", Duration.ofSeconds(5), () -> dee.offers().size(), 2);
    }

    /** The yes comes too late for this ride. But the phone is in somebody's hand again. */
    @Test
    void aLateAnswerEndsTheRest() throws InterruptedException {
        var place = CENTRE.plus(100_000, 0);
        var eli = driver("eli", place).behaves(Behaviour.BY_HAND);
        api.ride("cas", place);
        eventually("Eli is asked", () -> eli.offers().size(), 1);
        Thread.sleep(2_200);                                      // the window is 2 s
        api.ride("dan", place);
        Thread.sleep(1_500);
        assertThat(eli.offers()).as("resting").hasSize(1);
        assertThat(eli.answer(eli.offers().getFirst(), true)).as("too late").isEqualTo(409);
        eventually("back at work", Duration.ofSeconds(5), () -> eli.offers().size(), 2);
    }
}
