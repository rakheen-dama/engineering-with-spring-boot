package com.engineeringwithspringboot.showcase.instagram.processing.media;

import com.engineeringwithspringboot.showcase.instagram.processing.support.OurFault;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * What is published of one picture: each width as WebP and as JPEG, and a tiny preview that travels inside the post
 * (contracts/media.md, "The published files"). One ffmpeg makes them all, so the picture is decoded once. Nothing but its points
 * gets into them.
 */
public record PictureFiles(List<Picture> pictures, String preview) {

    /** Names as they are published, next to each other. */
    public record Picture(int width, int height, String webp, String jpeg) {

        static Picture of(Size size) {
            return new Picture(size.width(), size.height(), size.width() + ".webp", size.width() + ".jpg");
        }
    }

    /** One way to make the preview; the first that is short enough is taken. */
    private record Tiny(int longest, int quality) {

        String file() {
            return "tiny-" + longest + "-" + quality + ".webp";
        }
    }

    private static final List<Tiny> TINY = List.of(new Tiny(24, 60), new Tiny(24, 20), new Tiny(16, 20), new Tiny(16, 0));
    /** What a decoder hands on besides the picture: ffmpeg would write the source's colour profile into each file. */
    private static final String NOTHING_ELSE = ",sidedata=mode=delete";
    private static final String DATA = "data:image/webp;base64,";
    private static final int LONGEST_PREVIEW = 1024;

    /** The largest: what a page reserves its space by. */
    public Picture largest() {
        return pictures.getLast();
    }

    /**
     * ffmpeg's arguments after the input.
     *
     * @param before filters that end with the picture upright, in the largest of {@code sizes}
     */
    static List<String> arguments(String before, List<Size> sizes, Path folder) {
        var largest = sizes.getLast();
        var graph = new StringBuilder("[0:v:0]" + before + NOTHING_ELSE + ",format=gbrp,setsar=1,split=" + (sizes.size() + TINY.size()));
        var ends = new StringBuilder();
        var outputs = new ArrayList<String>();
        for (var size : sizes) {
            int w = size.width();
            graph.append("[s").append(w).append(']');
            ends.append(";[s%d]scale=%s:flags=bicubic,split[a%d][b%d]".formatted(w, size, w, w))
                    .append(";[a%d]format=bgra[webp%d];[b%d]scale=out_range=full:out_color_matrix=bt601,format=yuvj420p[jpeg%d]"
                            .formatted(w, w, w, w));
            var picture = Picture.of(size);
            outputs.addAll(webp("webp" + w, 80, folder.resolve(picture.webp())));
            outputs.addAll(output("jpeg" + w, "-q:v", "4", "-f", "mjpeg", folder.resolve(picture.jpeg()).toString()));
        }
        for (int i = 0; i < TINY.size(); i++) {
            graph.append("[t").append(i).append(']');
            ends.append(";[t%d]scale=%s:flags=area,format=bgra[tiny%d]".formatted(i, largest.within(TINY.get(i).longest()), i));
            outputs.addAll(webp("tiny" + i, TINY.get(i).quality(), folder.resolve(TINY.get(i).file())));
        }
        var all = new ArrayList<>(List.of("-filter_complex", graph.append(ends).toString()));
        all.addAll(outputs);
        return all;
    }

    private static List<String> webp(String from, int quality, Path file) {
        return output(from, "-c:v", "libwebp", "-quality", Integer.toString(quality), "-f", "webp", file.toString());
    }

    /** {@code bitexact}: else ffmpeg signs each JPEG with a comment. */
    private static List<String> output(String from, String... how) {
        var all = new ArrayList<>(List.of("-map", "[" + from + "]", "-map_metadata", "-1", "-frames:v", "1", "-threads", "1",
                "-flags:v", "+bitexact"));
        all.addAll(List.of(how));
        return all;
    }

    /** What ffmpeg wrote. @throws Unusable when it was content, but there is no picture */
    static PictureFiles in(Path folder, List<Size> sizes) {
        var pictures = sizes.stream().map(Picture::of).toList();
        for (var picture : pictures) {
            if (!Whole.jpeg(folder.resolve(picture.jpeg())) || !Whole.webp(folder.resolve(picture.webp()))) {
                throw new Unusable(Reason.DAMAGED);
            }
        }
        return new PictureFiles(pictures, TINY.stream().map(t -> preview(folder.resolve(t.file())))
                .filter(p -> p.length() <= LONGEST_PREVIEW).findFirst()
                .orElseThrow(() -> new OurFault("even the smallest preview is too long")));
    }

    private static String preview(Path file) {
        try {
            if (!Whole.webp(file)) {
                throw new Unusable(Reason.DAMAGED);
            }
            return DATA + Base64.getEncoder().encodeToString(Files.readAllBytes(file));
        } catch (IOException e) {
            throw new OurFault("can't read a file on our own disk: " + e);
        }
    }
}
