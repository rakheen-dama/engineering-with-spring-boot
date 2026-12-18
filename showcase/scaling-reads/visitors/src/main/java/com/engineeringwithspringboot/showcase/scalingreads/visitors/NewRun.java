package com.engineeringwithspringboot.showcase.scalingreads.visitors;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * A crowd to play.
 *
 * @param scenario           {@code at-once}: {@code visitors} people open the product in the same moment; {@code stream}:
 *                           {@code readsPerSecond} people open a page each second, for {@code seconds}
 * @param share              of 100 readers in a stream, how many want this product; the others spread over 500
 * @param reviewEverySeconds in a stream: somebody new reviews the product this often; 0: nobody does
 */
record NewRun(@NotNull @Pattern(regexp = "at-once|stream", message = "must be at-once or stream") String scenario,
              @NotNull @Min(1) Long productId,
              @Min(1) @Max(300) Integer visitors,
              @Min(1) @Max(300) Integer readsPerSecond,
              @Min(1) @Max(100) Integer share,
              @Min(0) @Max(60) Integer reviewEverySeconds,
              @Min(1) @Max(120) Integer seconds) {

    NewRun {
        visitors = visitors == null ? 300 : visitors;
        readsPerSecond = readsPerSecond == null ? 200 : readsPerSecond;
        share = share == null ? 100 : share;
        reviewEverySeconds = reviewEverySeconds == null ? 0 : reviewEverySeconds;
        seconds = seconds == null ? 20 : seconds;
    }

    boolean stream() {
        return scenario.equals("stream");
    }

    int reads() {
        return stream() ? readsPerSecond * seconds : visitors;
    }

    int reviews() {
        return stream() && reviewEverySeconds > 0 ? seconds / reviewEverySeconds : 0;
    }
}
