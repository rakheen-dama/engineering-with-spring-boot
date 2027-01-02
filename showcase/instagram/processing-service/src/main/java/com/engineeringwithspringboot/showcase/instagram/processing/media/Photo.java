package com.engineeringwithspringboot.showcase.instagram.processing.media;

import com.engineeringwithspringboot.showcase.instagram.processing.support.OurFault;
import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * What a photo's file says about it, read here and not by a decoder: the size is checked before anything is decoded, and whether
 * the file is all there.
 *
 * @param width       as stored, before it is turned
 * @param orientation EXIF's, 1 to 8: how it has to be turned or mirrored
 * @param transparent parts of it may be
 * @param deep        16 bits a colour instead of 8
 * @param wide        its colours are Display P3's, as an iPhone's are
 * @param parts       what of the file is the picture
 */
record Photo(Format format, int width, int height, int orientation, boolean transparent, boolean deep, boolean wide,
             Parts parts) {

    private static final int MOST_PIXELS = 51_200_000;
    private static final int LONGEST_SIDE = 16_000;
    /** The same for ffmpeg, which counts each row as up to 63 points longer than it is. */
    static final int MOST_PIXELS_IN_MEMORY = MOST_PIXELS + 64 * LONGEST_SIDE;

    /** @throws Unusable when it isn't a photo we take */
    static Photo read(Path file) {
        var format = Format.of(file);
        try {
            var photo = switch (format) {
                case JPEG -> JpegFile.read(ByteBuffer.wrap(Files.readAllBytes(file)));
                case PNG -> PngFile.read(ByteBuffer.wrap(Files.readAllBytes(file)));
                case WEBP -> WebpFile.read(ByteBuffer.wrap(Files.readAllBytes(file)));
                case HEIC -> throw new Unusable(Reason.HEIC);
                default -> throw new Unusable(Reason.NOT_A_PHOTO);
            };
            return photo.checked();
        } catch (BufferUnderflowException | IllegalArgumentException | IndexOutOfBoundsException | ArithmeticException e) {       // it goes on after its end
            throw new Unusable(Reason.DAMAGED);
        } catch (IOException e) {
            throw new OurFault("can't read a file on our own disk: " + e);
        }
    }

    /** Also asked as soon as the size is known: of a photo that is too large, nobody wants to hear that its end is missing. */
    static void checkSize(int width, int height) {
        if (width < 1 || height < 1) {
            throw new Unusable(Reason.NOT_A_PHOTO);
        }
        if (Math.max(width, height) > LONGEST_SIDE || (long) width * height > MOST_PIXELS) {
            throw new Unusable(Reason.PICTURE_TOO_LARGE);
        }
    }

    private Photo checked() {
        checkSize(width, height);
        return this;
    }

    /** It lies on its side: upright, its width is what is stored as its height. */
    boolean onItsSide() {
        return orientation > 4;
    }

    /** The file as ffmpeg gets it: the picture, and nothing that is said about it. */
    void write(Path to) {
        try {
            parts.write(to);
        } catch (IOException e) {
            throw new OurFault("can't write a file on our own disk: " + e);
        }
    }

    /** What is published of it. */
    List<Size> sizes() {
        return onItsSide() ? Size.of(height, width) : Size.of(width, height);
    }

    long pixels() {
        return (long) width * height;
    }
}
