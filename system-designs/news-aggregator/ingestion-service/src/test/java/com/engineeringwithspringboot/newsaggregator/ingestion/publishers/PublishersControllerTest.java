package com.engineeringwithspringboot.newsaggregator.ingestion.publishers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.time.InstantSource;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

/** Registration bounds every field that ends up in an article event. */
class PublishersControllerTest {

    private final Publishers publishers = mock(Publishers.class);
    private final PublishersController controller =
            new PublishersController(publishers, InstantSource.fixed(Instant.parse("2026-12-16T00:00:00Z")));

    @Test
    void aRegionOf16CharactersIsAccepted() {
        assertThatNoException().isThrownBy(() -> controller.register(registration("A".repeat(16))));
        verify(publishers).register(anyString(), anyString(), anyString(), anyString(), any());
    }

    @Test
    void aRegionOf17CharactersIsRefused() {
        assertThatThrownBy(() -> controller.register(registration("A".repeat(17))))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
        verify(publishers, never()).register(anyString(), anyString(), anyString(), anyString(), any());
    }

    private static PublishersController.Registration registration(String region) {
        return new PublishersController.Registration("wire-1", "Wire", region, "https://example.com/rss");
    }
}
