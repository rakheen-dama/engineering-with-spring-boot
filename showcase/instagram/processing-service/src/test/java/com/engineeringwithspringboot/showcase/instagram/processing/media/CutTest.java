package com.engineeringwithspringboot.showcase.instagram.processing.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

/** Where a video is cut: always every 4 s, wherever the source's keyframes are. */
class CutTest {

    private static final Ratio R25 = Ratio.of(25);

    /** A source at 25 pictures a second that starts at 10 s. */
    private static Cut cut(int frames, int framesBetweenKeyframes) {
        var times = LongStream.range(0, frames).map(i -> 10_000_000 + i * 40_000).toArray();
        var keys = LongStream.range(0, (frames + framesBetweenKeyframes - 1) / framesBetweenKeyframes)
                .map(i -> 10_000_000 + i * framesBetweenKeyframes * 40_000).toArray();
        return Cut.of(times, keys, new PictureTimes(times, keys).end(Ratio.of(1, 25), 0), R25);
    }

    @Test
    void fourSecondsEachWhateverTheKeyframesAre() {
        assertThat(cut(300, 50).count()).as("12 s").isEqualTo(3);
        assertThat(cut(1500, 50).count()).as("60 s").isEqualTo(15);
        assertThat(cut(2250, 50).count()).as("90 s").isEqualTo(23);

        var oneKeyframe = cut(1500, 10_000);
        assertThat(oneKeyframe.count()).as("60 s with one keyframe").isEqualTo(15);
        assertThat(oneKeyframe.chunks()).hasSize(1);
        assertThat(oneKeyframe.pieces()).allSatisfy(p -> assertThat(p.frames()).isEqualTo(100));

        var often = cut(300, 1);
        assertThat(often.count()).as("12 s, every picture a keyframe").isEqualTo(3);
        assertThat(often.chunks()).hasSize(3);
    }

    @Test
    void aRestOfASecondIsAPieceAndLessBelongsToTheLast() {
        assertThat(cut(324, 50).pieces()).extracting(Cut.Piece::frames).containsExactly(100L, 100L, 124L);
        assertThat(cut(325, 50).pieces()).extracting(Cut.Piece::frames).containsExactly(100L, 100L, 100L, 25L);
        assertThat(cut(3, 50).pieces()).extracting(Cut.Piece::frames).containsExactly(3L);
    }

    @Test
    void everyPictureIsInExactlyOnePiece() {
        for (int frames : new int[] {1, 99, 100, 101, 149, 150, 1499, 2157}) {
            long next = 0;
            for (var piece : cut(frames, 63).pieces()) {
                assertThat(piece.first()).isEqualTo(next);
                next += piece.frames();
            }
            assertThat(next).isEqualTo(frames);
        }
    }

    /** 8 s of pictures and 20 s of talk: pieces like any others, the later ones all of the last picture. */
    @Test
    void theLastPictureIsHeldUntilTheEnd() {
        var times = LongStream.range(0, 200).map(i -> 10_000_000 + i * 40_000).toArray();
        var pictures = new PictureTimes(times, new long[] {times[0], times[100]});
        var cut = Cut.of(times, pictures.keyframes(), pictures.end(Ratio.of(1, 25), 30_000_000), R25);
        assertThat(cut.length()).isEqualTo(Ratio.of(20));
        assertThat(cut.pieces()).extracting(Cut.Piece::frames).containsExactly(100L, 100L, 100L, 100L, 100L);
        assertThat(cut.pieces()).extracting(Cut.Piece::held).containsExactly(null, null, 199L, 199L, 199L);
        assertThat(cut.pieces().getLast().chunk().index()).isEqualTo(1);
    }

    @Test
    void theEndOfTheSoundIsTheDraftsOnlyIfItIsLaterByMoreThanItsPadding() {
        var pictures = new PictureTimes(new long[] {10_000_000, 10_040_000}, new long[] {10_000_000});
        assertThat(pictures.end(Ratio.of(1, 25), 10_110_000)).isEqualTo(Ratio.parse("10.08"));
        assertThat(pictures.end(Ratio.of(1, 25), 10_200_000)).isEqualTo(Ratio.parse("10.2"));
        assertThat(pictures.end(Ratio.of(1, 25), 0)).isEqualTo(Ratio.parse("10.08"));
    }

    /** What a hostile file may claim. */
    @Test
    void aMillionKeyframesMakeNoMorePiecesThanOne() {
        var all = LongStream.range(0, 1_400_000).map(i -> 10_000_000 + i * 400).toArray();
        assertThat(Cut.of(all, all, Ratio.of(570), Ratio.of(30)).chunks()).hasSize(140);
    }

    /** A piece is made from the last keyframe at or before its first picture, and its chunk reaches past its last. */
    @Test
    void aPieceFindsAllItNeedsInItsChunk() {
        var cut = cut(1000, 130);
        for (var piece : cut.pieces()) {
            double begins = 10 + piece.first() / 25.0;
            double keyframe = 10 + Math.floor(piece.first() / 130.0) * 130 / 25.0;
            assertThat(piece.chunk().seek().toDouble()).isCloseTo(keyframe + 0.15, within(1e-9));
            assertThat(cut.end(piece.chunk()).toDouble()).isGreaterThanOrEqualTo(begins + piece.frames() / 25.0 + 0.499);
        }
    }

    @Test
    void wholePicturesAtAFilmsRate() {
        var rate = Ratio.parse("24000/1001");
        var times = LongStream.range(0, 2157).map(i -> 10_000_000 + Math.round(i * 1001 / 24000.0 * 1e6)).toArray();
        var cut = Cut.of(times, new long[] {times[0]}, new PictureTimes(times, times).end(Ratio.of(1).by(rate), 0), rate);
        assertThat(cut.frames()).isEqualTo(2157);
        assertThat(cut.piece(0).frames()).as("4.004 s").isEqualTo(96);
        assertThat(cut.count()).isEqualTo(23);
    }
}
