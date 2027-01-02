package com.engineeringwithspringboot.showcase.instagram.processing.draft;

import com.engineeringwithspringboot.showcase.instagram.processing.media.Cut;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Cut.Piece;
import com.engineeringwithspringboot.showcase.instagram.processing.media.PictureFiles;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Playlists.Bits;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Quality;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Ratio;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Source;
import io.temporal.activity.ActivityInterface;

/**
 * The steps that run ffmpeg on a video. Each fetches what it needs from storage and puts back what it made, under names that
 * don't change, so any worker can do it, and do it again.
 */
@ActivityInterface
public interface VideoTasks {

    record PieceOrder(String draftId, Piece piece, Quality quality, Ratio rate, Ratio zero, int rotation) {
    }

    /**
     * @param tries how often ffmpeg was started on it
     * @param lost  how many of those ended with a worker that died
     * @param bytes of the piece alone
     */
    record PieceDone(int tries, int lost, long bytes) {
    }

    Source check(String draftId);

    Cut cut(String draftId, Source source);

    PieceDone transcode(PieceOrder order);

    Bits sound(String draftId, Cut cut);

    /** One picture from a third into the video, as a photo would be published. */
    PictureFiles stills(String draftId, Source source, Cut cut);
}
