package com.engineeringwithspringboot.showcase.youtube.processing.runs;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.engineeringwithspringboot.showcase.youtube.processing.clip.VideoService;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.VideoService.Page;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.VideoService.Waiting;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Away;
import com.engineeringwithspringboot.showcase.youtube.processing.support.Refused;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class WaitingClipsTest {

    private final VideoService videoService = mock();
    private final Runs runs = mock();
    private final List<Waiting> clips = Stream.generate(() -> new Waiting(UUID.randomUUID(), Instant.now())).limit(6).toList();

    private void cantStart(int clip, RuntimeException why) {
        when(runs.start(eq(clips.get(clip).clipId()), any(), any())).thenThrow(why);
    }

    private static Refused away() {
        return new Refused(Refused.Code.TEMPORAL_UNAVAILABLE, "away");
    }

    private void started(int clip, int howOften) {
        verify(runs, times(howOften)).start(eq(clips.get(clip).clipId()), any(), eq(null));
    }

    @Test
    void oneThatCantBeStartedDoesntHideTheOthers() {
        when(videoService.waiting(null)).thenReturn(new Page(clips, null));
        cantStart(0, away());
        cantStart(2, new IllegalStateException("something about this one"));
        new WaitingClips(videoService, runs).start();
        for (int i = 0; i < clips.size(); i++) {
            started(i, 1);
        }
    }

    @Test
    void itAsksUntilThereAreNoMore() {
        when(videoService.waiting(null)).thenReturn(new Page(clips.subList(0, 3), "more"));
        when(videoService.waiting("more")).thenReturn(new Page(clips.subList(3, 6), null));
        cantStart(1, away());
        new WaitingClips(videoService, runs).start();
        started(5, 1);
    }

    @Test
    void itStopsWhenTemporalIsAway() {
        when(videoService.waiting(null)).thenReturn(new Page(clips, "more"));
        for (int i = 0; i < clips.size(); i++) {
            cantStart(i, away());
        }
        new WaitingClips(videoService, runs).start();
        started(2, 1);
        started(3, 0);
        verify(videoService, never()).waiting("more");
    }

    @Test
    void itStopsWhenVideoServiceIsAway() {
        when(videoService.waiting(null)).thenReturn(new Page(clips, "more"));
        when(videoService.waiting("more")).thenThrow(new Away("video-service"));
        new WaitingClips(videoService, runs).start();
        started(5, 1);
    }

    /** A page that names itself as the next would never end. */
    @Test
    void itDoesntGoRoundInCircles() {
        when(videoService.waiting(null)).thenReturn(new Page(clips, "more"));
        when(videoService.waiting("more")).thenReturn(new Page(List.of(), "more"));
        new WaitingClips(videoService, runs).start();
        verify(videoService, times(1)).waiting("more");
    }
}
