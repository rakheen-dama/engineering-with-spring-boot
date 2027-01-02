package com.engineeringwithspringboot.showcase.instagram.processing.media;

import com.engineeringwithspringboot.showcase.instagram.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Cut.Chunk;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Cuts an uploaded file without encoding it again (youtube/docs-media.md, steps 2 to 4): first into a tidy file of our own with only
 * the picture and the sound in it, then that at its keyframes into chunks. Space is short, so the source goes as soon as the
 * tidy file is there, and each chunk once it has been handed on.
 */
@Component
public class Cutter {

    /** Where the files go as soon as they are there; they are deleted when it returns. */
    public interface Taker {

        void sound(Path file);

        void chunk(Chunk chunk, Path file);
    }

    /** In an MP4 file, and in a Matroska file. */
    static final List<String> CUT_OFF = List.of("partial file", "File ended prematurely");

    private static final long MICROS = 1_000_000;
    /** So many seconds may be missing at the end of a file that was cut off: nobody would upload it again for less. */
    private static final double MISSED = 1;
    private static final String NO_MORE_THAN_720 = "scale=w='if(gte(iw,ih),min(iw,1280),min(iw,720))'"
            + ":h='if(gte(iw,ih),min(ih,720),min(ih,1280))':force_original_aspect_ratio=decrease:force_divisible_by=2,"
            + "format=yuv420p";

    private final Tools tools;
    private final Duration maxLength;

    Cutter(Tools tools, ProcessingProperties properties) {
        this.tools = tools;
        this.maxLength = properties.limits().videoLength();
    }

    /** Deletes {@code file}. @throws Unusable when ffmpeg can't read it after all, or it is too long after all */
    public Cut cut(Path file, Source source, Taker taker) {
        try {
            return cutAll(file, source, taker);
        } catch (Tools.Failed e) {
            throw e.as(Reason.DAMAGED);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Cut cutAll(Path file, Source source, Taker taker) throws IOException {
        var clock = new Clock(maxLength);
        long most = Math.max(64 * Limits.MB, 2 * Files.size(file));       // a file of ours, at most
        var folder = file.getParent();
        var whole = folder.resolve("whole.mkv");
        var lastPicture = last(file, source.format(), Integer.toString(source.picture()), clock);      // the copy doesn't keep its length
        var said = tidy(file, source, whole, clock.limits(most));
        Files.delete(file);
        long soundEnd = 0;
        if (source.sound() != null) {
            var sound = folder.resolve("sound.mka");
            tools.ffmpeg("sound-copy", clock.limits(most), with(Tools.open(), "-copyts", "-i", whole,
                    "-map", "0:a:0", "-c", "copy", "-f", "matroska", sound));
            soundEnd = last(sound, Format.MATROSKA, "a:0", clock).end();
            clock.pause(() -> taker.sound(sound));
            Files.delete(sound);
        }
        var pictures = pictures(whole, clock);
        long pictureEnd = pictures.times()[pictures.times().length - 1] + lastPicture.length();
        var end = pictures.end(source.frameTime(), Math.max(pictureEnd, soundEnd));
        double seconds = end.minus(pictures.start()).toDouble();
        if (seconds > Check.seconds(maxLength)) {                    // the file's header may have said something else
            throw new Unusable(Reason.TOO_LONG);
        }
        if (cutOff(said) && source.declared() != null && source.declared() - seconds > MISSED) {
            throw new Unusable(Reason.DAMAGED);
        }
        if (pictures.longestWithoutKeyframe() <= 20 * MICROS) {
            return chunks(whole, Cut.of(pictures.times(), pictures.keyframes(), end, source.rate()), most, clock, taker);
        }
        var spaced = folder.resolve("spaced.mkv");
        clock.pause(() -> space(whole, spaced, (long) seconds));          // it has a limit of its own
        Files.delete(whole);
        var often = pictures(spaced, clock);
        return chunks(spaced, Cut.of(often.times(), often.keyframes(), end, source.rate()), most, clock, taker);
    }

    /**
     * ffmpeg came to the file's end before its index did, or before the part it was in did. Damage in the middle doesn't sound
     * like this, nor does a file that is only shorter than its header says. (An AVI or MPEG-TS file doesn't know what it has
     * lost.)
     */
    private static boolean cutOff(String said) {
        return CUT_OFF.stream().anyMatch(said::contains);
    }

    private LastPacket last(Path file, Format format, String stream, Clock clock) {
        return tools.ffprobe("last-packet", clock.limits(20 * Limits.MB), with(Tools.open(format), "-fflags", "+genpts",
                "-select_streams", stream, "-show_entries", "packet=pts_time,duration_time", "-of", "csv=p=0", file),
                LastPacket::read);
    }

    /** The picture and the sound as they are, times from about 10 s on, nothing else: no flags, titles or chapters. */
    private String tidy(Path file, Source source, Path whole, Limits limits) {
        var arguments = with(List.of("-fflags", "+genpts"), Tools.open(source.format()).toArray());
        arguments.addAll(with(List.of("-display_rotation", "0", "-i", file.toString(), "-map", "0:" + source.picture())));
        if (source.sound() != null) {
            arguments.addAll(List.of("-map", "0:" + source.sound()));
        }
        arguments.addAll(List.of("-c", "copy", "-map_metadata", "-1", "-map_chapters", "-1", "-output_ts_offset", "10",
                "-t", Long.toString(maxLength.toSeconds() + 5), "-f", "matroska", whole.toString()));
        return tools.ffmpeg("tidy", limits, arguments);
    }

    private PictureTimes pictures(Path file, Clock clock) {
        var pictures = tools.ffprobe("keyframes", clock.limits(20 * Limits.MB), with(Tools.open(), "-select_streams", "v:0",
                "-show_entries", "packet=pts_time,flags", "-of", "csv=p=0", file), PictureTimes::read);
        if (pictures.times().length == 0) {
            throw new Unusable(Reason.DAMAGED);
        }
        return pictures;
    }

    /**
     * A keyframe every 4 s, for a source with few: else each piece would be decoded from far before it begins. At most 20 Mbit/s,
     * so that the limit on the file follows from the length: a noisy picture at 60 a second needs 50 otherwise.
     */
    private void space(Path whole, Path spaced, long seconds) {
        var limits = new Limits(Duration.ofSeconds(30 + seconds), Duration.ofSeconds(60 + 2 * seconds),
                (64 + 3 * seconds) * Limits.MB);
        tools.ffmpeg("space-keyframes", limits, with(Tools.open(), "-copyts", "-i", whole, "-map", "0:v:0",
                "-vf", NO_MORE_THAN_720, "-fps_mode", "passthrough", "-c:v", "libx264", "-preset", "ultrafast", "-crf", "16",
                "-maxrate", "20M", "-bufsize", "20M", "-threads", "1", "-force_key_frames", "expr:gte(t,n_forced*4)", "-avoid_negative_ts", "disabled",
                "-f", "matroska", spaced));
    }

    private Cut chunks(Path whole, Cut cut, long most, Clock clock, Taker taker) throws IOException {
        for (var chunk : cut.chunks()) {
            var file = whole.resolveSibling("chunk.mkv");
            tools.ffmpeg("chunk", clock.limits(most), with(Tools.open(), "-copyts", "-seek_timestamp", "1",
                    "-ss", chunk.seek().seconds(), "-i", whole, "-map", "0:v:0", "-c", "copy",
                    "-to", cut.end(chunk).seconds(), "-avoid_negative_ts", "disabled", "-f", "matroska", file));
            clock.pause(() -> taker.chunk(chunk, file));
            Files.delete(file);
        }
        return cut;
    }

    static ArrayList<String> with(List<String> first, Object... more) {
        var all = new ArrayList<>(first);
        for (var argument : more) {
            if (argument instanceof List<?> several) {
                several.forEach(one -> all.add(one.toString()));
            } else {
                all.add(argument.toString());
            }
        }
        return all;
    }

    /** Two minutes for all steps together, when videos may be 10 minutes long; more for longer ones. Uploads don't count. */
    private static final class Clock {

        private final Duration all;
        private final long started = System.nanoTime();
        private Duration paused = Duration.ZERO;

        Clock(Duration maxLength) {
            var two = Duration.ofMinutes(2);
            this.all = maxLength.dividedBy(5).compareTo(two) > 0 ? maxLength.dividedBy(5) : two;
        }

        Limits limits(long fileBytes) {
            var left = all.plus(paused).minusNanos(System.nanoTime() - started);
            return new Limits(left.isPositive() ? left : Duration.ofMillis(1), all.dividedBy(2), fileBytes);
        }

        void pause(Runnable other) {
            long now = System.nanoTime();
            other.run();
            paused = paused.plusNanos(System.nanoTime() - now);
        }
    }
}
