package com.engineeringwithspringboot.showcase.instagram.processing.media;

import java.util.ArrayList;
import java.util.List;

/**
 * How a video is divided (youtube/docs-media.md, "The idea"). Its <b>pieces</b> are a grid of whole pictures on the published
 * timeline, 4 s each, whatever the source's keyframes are. The source itself is cut at its keyframes into <b>chunks</b>; a
 * piece is made from one chunk, which begins at the last keyframe before it. Pieces that start from the same keyframe share
 * a chunk.
 *
 * @param rate   pictures a second
 * @param zero   the time in the chunks that is the video's 0
 * @param frames how many pictures the video has
 * @param last   the number of the source's last picture: the video may go on after it
 */
public record Cut(Ratio rate, Ratio zero, long frames, Long last, List<Chunk> chunks) {

    /** @param seek where to look for its keyframe; {@code from}, {@code to}: its first and last piece */
    public record Chunk(int index, Ratio seek, int from, int to) {
    }

    /**
     * @param first the number of its first picture
     * @param held  when the source's last picture is over before this piece begins: the number of that one, which is shown all
     *              through it. Else null
     */
    public record Piece(int index, long first, long frames, Chunk chunk, Long held) {
    }

    private static final Ratio SPARE = Ratio.of(1, 2);

    /** From the times of all pictures and of the keyframes among them, both in microseconds and in order, and when it ends. */
    static Cut of(long[] pictures, long[] keyframes, Ratio end, Ratio rate) {
        var origin = micros(pictures[0]);
        long frames = Math.max(1, end.minus(origin).times(rate).round());
        // A sixteenth of a picture later, so that taking every second one of 60 a second never hangs on a rounded half.
        var zero = origin.plus(Ratio.of(1, 16).by(rate));

        var keys = keyframes;                  // kept as plain numbers: a file can claim a million of them
        if (keys.length == 0 || micros(keys[0]).compareTo(origin.plus(Ratio.of(1).by(rate))) > 0) {
            keys = new long[keyframes.length + 1];
            keys[0] = pictures[0];
            System.arraycopy(keyframes, 0, keys, 1, keyframes.length);
        }
        long last = micros(pictures[pictures.length - 1]).minus(zero).times(rate).round();
        var cut = new Cut(rate, zero, frames, last, List.of());
        var chunks = new ArrayList<Chunk>();
        int key = 0;
        int usedLast = -1;
        for (int piece = 0; piece < cut.count(); piece++) {
            long first = piece * cut.size();
            while (key + 1 < keys.length && micros(keys[key + 1]).minus(zero).times(rate).round() <= first) {
                key++;
            }
            if (key == usedLast) {
                var chunk = chunks.removeLast();
                chunks.add(new Chunk(chunk.index(), chunk.seek(), chunk.from(), piece));
                continue;
            }
            // A little after the keyframe: ffmpeg aims 0.13 s early when pictures are stored out of order.
            var keyframe = micros(keys[key]);
            var next = key + 1 < keys.length ? micros(keys[key + 1]) : keyframe.plus(Ratio.of(10));
            var after = Ratio.of(15, 100).min(next.minus(keyframe).times(Ratio.of(1, 2)));
            chunks.add(new Chunk(chunks.size(), keyframe.plus(after), piece, piece));
            usedLast = key;
        }
        return new Cut(rate, zero, frames, last, List.copyOf(chunks));
    }

    private static Ratio micros(long time) {
        return Ratio.of(time, 1_000_000);
    }

    /** A keyframe every so many pictures: 2 s. */
    static long gop(Ratio rate) {
        return rate.times(Ratio.of(2)).round();
    }

    private long size() {
        return 2 * gop(rate);
    }

    /** How many pieces. A rest of a second or more is one more; a shorter one belongs to the last. */
    public int count() {
        long whole = Math.max(1, frames / size());
        return (int) (2 * (frames - whole * size()) >= gop(rate) ? whole + 1 : whole);
    }

    public Piece piece(int index) {
        long first = index * size();
        var chunk = chunks.stream().filter(c -> c.to() >= index).findFirst().orElseThrow();
        return new Piece(index, first, index == count() - 1 ? frames - first : size(), chunk,
                last != null && first > last ? last : null);
    }

    /** One picture, as a piece of its own. */
    public Piece picture(long number) {
        int index = (int) Math.min(number / size(), count() - 1);
        return new Piece(index, number, 1, piece(index).chunk(), last != null && number > last ? last : null);
    }

    /** In seconds. */
    public Ratio length() {
        return Ratio.of(frames).by(rate);
    }

    /** Where a chunk ends: half a second after its last piece, for pictures stored after the next keyframe but shown before. */
    Ratio end(Chunk chunk) {
        var last = piece(chunk.to());
        var origin = zero.minus(Ratio.of(1, 16).by(rate));
        return origin.plus(Ratio.of(last.first() + last.frames()).by(rate)).plus(SPARE);
    }

    public List<Piece> pieces() {
        var all = new ArrayList<Piece>();
        for (int i = 0; i < count(); i++) {
            all.add(piece(i));
        }
        return all;
    }
}
