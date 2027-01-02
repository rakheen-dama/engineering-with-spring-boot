package com.engineeringwithspringboot.showcase.instagram.processing.media;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

/** What a file is. Its first bytes say so, never its name or what its sender claims (contracts/media.md, "Limits"). */
public enum Format {
    JPEG("jpeg_pipe"), PNG("png_pipe"), WEBP("webp_pipe"), HEIC(null),
    /** ffmpeg compares these names whole: each is one format. */
    MP4("mov,mp4,m4a,3gp,3g2,mj2"), MATROSKA("matroska,webm"), AVI("avi"), MPEG_TS("mpegts"),
    OTHER(null);

    private static final Set<String> HEIC_BRANDS = Set.of("heic", "heix", "heim", "heis", "hevc", "hevx", "mif1", "msf1");
    private static final Set<String> AVIF_BRANDS = Set.of("avif", "avis");
    /** What a MOV file without {@code ftyp} may begin with. */
    private static final Set<String> QUICKTIME = Set.of("moov", "mdat", "wide", "free", "skip", "pnot");
    private static final int TS_PACKET = 188;
    private static final int ENOUGH = 512;

    private final String reader;

    Format(String reader) {
        this.reader = reader;
    }

    /** ffmpeg's name for what reads it. */
    String reader() {
        return reader;
    }

    boolean video() {
        return this == MP4 || this == MATROSKA || this == AVI || this == MPEG_TS;
    }

    static Format of(Path file) {
        try (var in = Files.newInputStream(file)) {
            return of(in.readNBytes(ENOUGH));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static Format of(byte[] first) {
        var text = new String(first, StandardCharsets.ISO_8859_1);
        if (text.startsWith("\u00ff\u00d8\u00ff")) {
            return JPEG;
        }
        if (text.startsWith("\u0089PNG\r\n\u001a\n")) {
            return PNG;
        }
        if (text.startsWith("RIFF")) {
            return text.startsWith("WEBP", 8) ? WEBP : text.startsWith("AVI ", 8) ? AVI : OTHER;
        }
        if (text.startsWith("\u001aE\u00df\u00a3")) {
            return MATROSKA;
        }
        if (text.startsWith("ftyp", 4)) {
            return branded(text);
        }
        if (text.length() > 8 && QUICKTIME.contains(text.substring(4, 8))) {
            return MP4;
        }
        return packets(first, 0) || packets(first, 4) ? MPEG_TS : OTHER;       // 4: a time before each packet, as cameras write it
    }

    /** A family of files that says itself which one it is: first its own brand, then those it also fits. */
    private static Format branded(String text) {
        int end = Math.min(text.length(), (text.charAt(2) << 8) + text.charAt(3));
        var own = text.substring(8, Math.min(12, text.length()));
        if (AVIF_BRANDS.contains(own)) {
            return OTHER;
        }
        for (int at = 8; at + 4 <= end; at += at == 8 ? 8 : 4) {
            if (HEIC_BRANDS.contains(text.substring(at, at + 4))) {
                return HEIC;
            }
        }
        return HEIC_BRANDS.contains(own) ? HEIC : MP4;
    }

    private static boolean packets(byte[] first, int before) {
        int next = before + TS_PACKET + before;
        return first.length > next && first[before] == 0x47 && first[next] == 0x47;
    }
}
