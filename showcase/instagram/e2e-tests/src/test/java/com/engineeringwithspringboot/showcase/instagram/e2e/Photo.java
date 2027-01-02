package com.engineeringwithspringboot.showcase.instagram.e2e;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Random;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;

/** The file to post, its fingerprint, and a look at what was made of it. */
final class Photo {

    static final int WIDTH = 3000;
    static final int HEIGHT = 2250;

    private Photo() {
    }

    /** Coloured noise, the same each time: it compresses badly, so the file is more than one part of 5 MiB, and under 8 MB. */
    static byte[] jpeg() {
        var random = new Random(7);
        var picture = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < HEIGHT; y++) {
            for (int x = 0; x < WIDTH; x++) {
                picture.setRGB(x, y, random.nextInt(0x1000000));
            }
        }
        var writer = ImageIO.getImageWriters(ImageTypeSpecifier.createFromRenderedImage(picture), "jpeg").next();
        var file = new ByteArrayOutputStream();
        try (var out = ImageIO.createImageOutputStream(file)) {
            var how = writer.getDefaultWriteParam();
            how.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            how.setCompressionQuality(0.9f);
            writer.setOutput(out);
            writer.write(null, new IIOImage(picture, null, null), how);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            writer.dispose();
        }
        return file.toByteArray();
    }

    static BufferedImage open(byte[] jpeg) {
        try {
            return ImageIO.read(new ByteArrayInputStream(jpeg));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** contracts/media.md, "The fingerprint". */
    static String fingerprint(byte[] file) {
        int mib = 1 << 20;
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            hash.update((file.length + "\n").getBytes(UTF_8));
            hash.update(Arrays.copyOfRange(file, 0, Math.min(file.length, mib)));
            hash.update(Arrays.copyOfRange(file, Math.max(0, file.length - mib), file.length));
            return HexFormat.of().formatHex(hash.digest());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
