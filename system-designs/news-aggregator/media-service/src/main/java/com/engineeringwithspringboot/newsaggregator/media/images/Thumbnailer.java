package com.engineeringwithspringboot.newsaggregator.media.images;

import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.imageio.ImageIO;
import org.springframework.stereotype.Component;

/**
 * Three sizes of every image, cropped to 3:2 from the centre: small (150x100, phones), medium (300x200, desktop)
 * and large (600x400, high-density screens). A page picks one with {@code srcset}.
 */
@Component
public class Thumbnailer {

    public static final Map<String, int[]> SIZES = sizes();

    private static Map<String, int[]> sizes() {
        var sizes = new LinkedHashMap<String, int[]>();
        sizes.put("small", new int[] {150, 100});
        sizes.put("medium", new int[] {300, 200});
        sizes.put("large", new int[] {600, 400});
        return sizes;
    }

    /** Larger images are refused before they are decoded: a small file can declare a huge bitmap. */
    static final int MAX_PIXELS = 40_000_000;

    /** Size name to JPEG bytes. */
    public Map<String, byte[]> render(byte[] original) {
        var source = decode(original);
        var out = new LinkedHashMap<String, byte[]>();
        SIZES.forEach((name, size) -> out.put(name, jpeg(crop(source, size[0], size[1]))));
        return out;
    }

    private static BufferedImage decode(byte[] original) {
        try (var input = ImageIO.createImageInputStream(new ByteArrayInputStream(original))) {
            var readers = input == null ? null : ImageIO.getImageReaders(input);
            if (readers == null || !readers.hasNext()) {
                throw new ImageUnavailable("not an image this service can read", null);
            }
            var reader = readers.next();
            try {
                reader.setInput(input, true, true);
                long pixels = (long) reader.getWidth(0) * reader.getHeight(0);
                if (pixels > MAX_PIXELS) {
                    throw new ImageUnavailable("image of " + pixels + " pixels (at most " + MAX_PIXELS + ")", null);
                }
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (IOException e) {
            throw new ImageUnavailable("not an image this service can read", e);
        }
    }

    private static BufferedImage crop(BufferedImage source, int width, int height) {
        double scale = Math.max((double) width / source.getWidth(), (double) height / source.getHeight());
        int scaledWidth = (int) Math.ceil(source.getWidth() * scale);
        int scaledHeight = (int) Math.ceil(source.getHeight() * scale);
        var target = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var g = target.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(source, (width - scaledWidth) / 2, (height - scaledHeight) / 2, scaledWidth, scaledHeight,
                    null);
        } finally {
            g.dispose();
        }
        return target;
    }

    private static byte[] jpeg(BufferedImage image) {
        var out = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "jpg", out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }
}
