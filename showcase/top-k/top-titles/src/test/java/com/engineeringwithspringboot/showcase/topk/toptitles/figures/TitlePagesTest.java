package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.engineeringwithspringboot.showcase.topk.toptitles.support.Refused;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Together;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Each takes about a megabyte: only sixteen are put together at once. */
class TitlePagesTest {

    @Test
    void oneTooManyWaitsForASecondAtMost() throws Exception {
        var arrived = new CountDownLatch(16);
        var goOn = new CountDownLatch(1);
        var figures = mock(Figures.class);
        when(figures.title(anyString())).thenAnswer(_ -> {
            arrived.countDown();
            goOn.await(20, TimeUnit.SECONDS);
            return null;
        });
        var pages = new TitlePages(figures);
        var sixteen = Together.start(16, _ -> pages.title("hw-0001"));
        try {
            assertThat(arrived.await(10, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> pages.title("hw-0002")).isInstanceOfSatisfying(Refused.class, e -> assertThat(e.code()).isEqualTo(Refused.Code.BUSY));
        } finally {
            goOn.countDown();
        }
        Together.results(sixteen);
        when(figures.title("hw-0003")).thenThrow(new IllegalStateException("broken"));
        for (int i = 0; i < 20; i++) {
            assertThatThrownBy(() -> pages.title("hw-0003")).hasMessage("broken");       // each gives its place back
        }
    }
}
