package com.engineeringwithspringboot.longrunningtasks.export;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/**
 * One request must not be able to occupy a worker without end: {@code pages} and
 * {@code pageMillis} are capped (and a huge page count used to overflow the renderer's counter).
 */
class ExportRequestTest {

    @Test
    void theLargestAllowedRequest_isAccepted() {
        assertThatCode(() -> new ExportRequest(1, 10_000, 10_000)).doesNotThrowAnyException();
    }

    @Test
    void tooManyPages_isRejected() {
        assertThatThrownBy(() -> new ExportRequest(1, 10_001, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExportRequest(1, Integer.MAX_VALUE, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void tooSlowAPage_isRejected() {
        assertThatThrownBy(() -> new ExportRequest(1, 1, 10_001)).isInstanceOf(IllegalArgumentException.class);
    }
}
