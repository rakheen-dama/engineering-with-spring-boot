package com.engineeringwithspringboot.showcase.instagram.processing.runs;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.engineeringwithspringboot.showcase.instagram.processing.draft.PostService;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.PostService.Page;
import com.engineeringwithspringboot.showcase.instagram.processing.draft.PostService.Waiting;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Away;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Refused;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class WaitingDraftsTest {

    private final PostService postService = mock();
    private final Runs runs = mock();
    private final List<Waiting> drafts = Stream.generate(() -> new Waiting(UUID.randomUUID(), Instant.now())).limit(6).toList();

    private void cantStart(int draft, RuntimeException why) {
        when(runs.start(eq(drafts.get(draft).draftId()), any(), any())).thenThrow(why);
    }

    private static Refused away() {
        return new Refused(Refused.Code.TEMPORAL_UNAVAILABLE);
    }

    private void started(int draft, int howOften) {
        verify(runs, times(howOften)).start(eq(drafts.get(draft).draftId()), any(), eq(null));
    }

    @Test
    void oneThatCantBeStartedDoesntHideTheOthers() {
        when(postService.waiting(null)).thenReturn(new Page(drafts, null));
        cantStart(0, away());
        cantStart(2, new IllegalStateException("something about this one"));
        new WaitingDrafts(postService, runs).start();
        for (int i = 0; i < drafts.size(); i++) {
            started(i, 1);
        }
    }

    @Test
    void itAsksUntilThereAreNoMore() {
        when(postService.waiting(null)).thenReturn(new Page(drafts.subList(0, 3), "more"));
        when(postService.waiting("more")).thenReturn(new Page(drafts.subList(3, 6), null));
        cantStart(1, away());
        new WaitingDrafts(postService, runs).start();
        started(5, 1);
    }

    @Test
    void itStopsWhenTemporalIsAway() {
        when(postService.waiting(null)).thenReturn(new Page(drafts, "more"));
        for (int i = 0; i < drafts.size(); i++) {
            cantStart(i, away());
        }
        new WaitingDrafts(postService, runs).start();
        started(2, 1);
        started(3, 0);
        verify(postService, never()).waiting("more");
    }

    @Test
    void itStopsWhenPostServiceIsAway() {
        when(postService.waiting(null)).thenReturn(new Page(drafts, "more"));
        when(postService.waiting("more")).thenThrow(new Away("post-service"));
        new WaitingDrafts(postService, runs).start();
        started(5, 1);
    }

    /** A page that names itself as the next would never end. */
    @Test
    void itDoesntGoRoundInCircles() {
        when(postService.waiting(null)).thenReturn(new Page(drafts, "more"));
        when(postService.waiting("more")).thenReturn(new Page(List.of(), "more"));
        new WaitingDrafts(postService, runs).start();
        verify(postService, times(1)).waiting("more");
    }
}
