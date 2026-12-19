package com.engineeringwithspringboot.showcase.youtube.processing.clip;

import com.engineeringwithspringboot.showcase.youtube.processing.media.Cut;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Cut.Piece;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Playlists.Bits;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Quality;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Ratio;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Source;
import io.temporal.activity.ActivityInterface;

/**
 * The steps that run ffmpeg: as many at once as there are transcoding slots. Each fetches what it needs from storage and puts
 * back what it made, under names that don't change, so any worker can do it, and do it again.
 */
@ActivityInterface
public interface MediaTasks {

    record PieceOrder(String clipId, Piece piece, Quality quality, Ratio rate, Ratio zero, int rotation) {
    }

    /**
     * @param done  false: cancelled in the middle
     * @param tries how often ffmpeg was started on it
     * @param lost  how many of those ended with a worker that died
     * @param bytes of all files it published; {@code pieceBytes}: of the piece alone
     */
    record PieceDone(boolean done, int tries, int lost, long pieceBytes, long bytes) {
    }

    record SoundDone(Bits bits, long bytes) {
    }

    Source check(String clipId);

    Cut cut(String clipId, Source source);

    PieceDone transcode(PieceOrder order);

    SoundDone sound(String clipId, Cut cut);

    /** @return its size */
    long still(PieceOrder order);
}
