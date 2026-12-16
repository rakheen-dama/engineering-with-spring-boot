package com.engineeringwithspringboot.newsaggregator.publishers;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import javax.imageio.ImageIO;
import org.springframework.stereotype.Component;

/**
 * A publisher's article images: 1200x800 JPEGs drawn from the file name, so every file has its own bytes and the
 * same name always gives the same bytes (a new version of an image is a new name). Drawn on every request (a few
 * milliseconds) rather than kept: the demo publishes for hours.
 */
@Component
class Images {

    byte[] jpeg(String name) {
        return draw(name);
    }

    private static byte[] draw(String name) {
        var image = new BufferedImage(1200, 800, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try {
            int hash = name.hashCode();
            g.setColor(new Color(hash & 0xFFFFFF));
            g.fillRect(0, 0, 1200, 800);
            g.setColor(new Color(~hash & 0xFFFFFF));
            g.fillOval(200 + Math.floorMod(hash >>> 8, 300), 150, 500, 500);
            // Shapes only, no text: the container image has no fonts (drawString fails without fontconfig).
            g.fillRect(Math.floorMod(hash, 1100), 650, 100, 100);
        } finally {
            g.dispose();
        }
        var out = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "jpg", out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }
}
