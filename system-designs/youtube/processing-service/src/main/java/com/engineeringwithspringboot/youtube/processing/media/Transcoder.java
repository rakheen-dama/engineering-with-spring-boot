package com.engineeringwithspringboot.youtube.processing.media;

import com.engineeringwithspringboot.youtube.processing.ProcessingProperties.Rung;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * The pipeline's media steps, the same commands whichever pipeline runs them (episode 4 changes who runs them and
 * when, not what they do):
 * <ol>
 *   <li>{@link #probe}: what was uploaded (container, codecs, size, duration);</li>
 *   <li>{@link #split}: cut the source at keyframes into chunks of at least the segment length, without re-encoding;</li>
 *   <li>{@link #transcode}: one chunk into one rung, an MPEG-TS segment whose timestamps continue from the chunks
 *       before it. Every rung is cut at the same points, so a player can switch rungs between any two segments
 *       (RFC 8216 6.2.4: variants must have matching timestamps);</li>
 *   <li>{@link #concat}: a rung's segments into one MP4 (the {@code renditions} output).</li>
 * </ol>
 */
@Component
public class Transcoder {

    /** What ffprobe says about a file. */
    public record Probe(double durationSeconds, String container, String videoCodec, String videoProfile,
                        int level, int width, int height, String audioCodec) {
    }

    /** A chunk of the source: its index, file, start and length on the source's timeline. */
    public record Chunk(int index, Path file, double startSeconds, double durationSeconds) {
    }

    private final Ffmpeg ffmpeg;

    public Transcoder(Ffmpeg ffmpeg) {
        this.ffmpeg = ffmpeg;
    }

    public Probe probe(Path file) {
        var root = ffmpeg.probe(file,
                "format=duration,format_name:stream=codec_type,codec_name,profile,level,width,height");
        String videoCodec = null, profile = null, audioCodec = null;
        int width = 0, height = 0, level = 0;
        for (var stream : root.withArray("streams")) {
            var type = stream.path("codec_type").asString("");
            if (type.equals("video") && videoCodec == null) {
                videoCodec = stream.path("codec_name").asString(null);
                profile = stream.path("profile").asString(null);
                level = stream.path("level").asInt(0);
                width = stream.path("width").asInt(0);
                height = stream.path("height").asInt(0);
            } else if (type.equals("audio") && audioCodec == null) {
                audioCodec = stream.path("codec_name").asString(null);
            }
        }
        if (videoCodec == null) {
            throw new Ffmpeg.ExitedWithError(file + " has no video stream");
        }
        var format = root.path("format");
        return new Probe(Double.parseDouble(format.path("duration").asString("0")),
                format.path("format_name").asString(""), videoCodec, profile, level, width, height, audioCodec);
    }

    public List<Chunk> split(Path source, Path dir, double segmentSeconds, Runnable tick) {
        ffmpeg.ffmpeg(List.of("-i", source.toString(), "-map", "0:v:0", "-map", "0:a:0?", "-c", "copy",
                "-f", "segment", "-segment_time", fmt(segmentSeconds), "-reset_timestamps", "1",
                dir.resolve("chunk_%04d.mkv").toString()), tick);
        try (Stream<Path> files = Files.list(dir)) {
            var sorted = files.filter(f -> f.getFileName().toString().startsWith("chunk_")).sorted().toList();
            var chunks = new ArrayList<Chunk>();
            double start = 0;
            for (int i = 0; i < sorted.size(); i++) {
                double duration = probe(sorted.get(i)).durationSeconds();
                chunks.add(new Chunk(i, sorted.get(i), start, duration));
                start += duration;
            }
            return chunks;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void transcode(Path chunk, double startSeconds, Rung rung, Path out, Runnable tick) {
        int w = rung.width(), h = rung.height(), v = rung.videoKbps();
        ffmpeg.ffmpeg(List.of("-i", chunk.toString(), "-map", "0:v:0", "-map", "0:a:0?",
                "-vf", "scale=%d:%d:force_original_aspect_ratio=decrease,pad=%d:%d:(ow-iw)/2:(oh-ih)/2,setsar=1"
                        .formatted(w, h, w, h),
                "-c:v", "libx264", "-preset", "veryfast", "-profile:v", "main", "-level:v", "3.1",
                "-pix_fmt", "yuv420p", "-b:v", v + "k", "-maxrate", (v * 11 / 10) + "k", "-bufsize", (v * 2) + "k",
                "-c:a", "aac", "-b:a", rung.audioKbps() + "k", "-ar", "48000", "-ac", "2",
                "-output_ts_offset", fmt(startSeconds), "-muxdelay", "0", "-f", "mpegts", out.toString()), tick);
    }

    public void concat(List<Path> segments, Path out, Runnable tick) {
        var list = "concat:" + String.join("|", segments.stream().map(Path::toString).toList());
        ffmpeg.ffmpeg(List.of("-i", list, "-c", "copy", "-bsf:a", "aac_adtstoasc", "-movflags", "+faststart",
                out.toString()), tick);
    }

    /** The RFC 6381 codecs string of an H.264 + AAC-LC stream, as an HLS multivariant playlist names it. */
    public static String codecs(Probe probe) {
        var profile = probe.videoProfile() == null ? "" : probe.videoProfile().toLowerCase(Locale.ROOT);
        var avc = profile.contains("high") ? "6400" : profile.contains("baseline") ? "42e0" : "4d40";
        var video = "avc1." + avc + "%02x".formatted(probe.level());
        return probe.audioCodec() == null ? video : video + ",mp4a.40.2";
    }

    static String fmt(double seconds) {
        return String.format(Locale.ROOT, "%.6f", seconds);
    }
}
