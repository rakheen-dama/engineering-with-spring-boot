package com.engineeringwithspringboot.showcase.instagram.processing.support;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.metadata.IIOMetadataNode;

/** Photos as cameras and programs write them, put together byte by byte: with what they say about themselves besides the picture. */
public final class Photos {

    /** In every block of metadata: nothing published may have it. */
    public static final String SECRET = "51.5072-SECRET";
    /** The corners of {@link #upright}: top left, top right, bottom left, bottom right. */
    public static final List<Color> CORNERS = List.of(new Color(200, 40, 40), new Color(40, 160, 60), new Color(40, 60, 200), new Color(220, 200, 60));

    private Photos() {
    }

    /** A whole and honest PNG in two colours: as large as it says, and next to nothing as a file. ffmpeg can't even write such a one. */
    public static byte[] enormous(int width, int height) {
        var header = ByteBuffer.allocate(13).putInt(width).putInt(height).put(new byte[] {1, 0, 0, 0, 0}).array();
        var rows = new ByteArrayOutputStream();
        try (var deflater = new Deflater(); var packing = new DeflaterOutputStream(rows, deflater)) {
            var row = new byte[1 + (width + 7) / 8];
            for (int i = 0; i < height; i++) {
                packing.write(row);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return join(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'}, chunk("IHDR", header), chunk("IDAT", rows.toByteArray()),
                chunk("IEND", new byte[0]));
    }

    /**
     * A progressive JPEG, black, whose last scan is there again and again: each is a hundred bytes, and makes a decoder go over the whole
     * picture.
     */
    public static byte[] manyScans(int width, int height, int scans) {
        var bytes = new ByteArrayOutputStream();
        var writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        var how = writer.getDefaultWriteParam();
        how.setProgressiveMode(ImageWriteParam.MODE_DEFAULT);
        try (var out = ImageIO.createImageOutputStream(bytes)) {
            writer.setOutput(out);
            writer.write(null, new IIOImage(new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY), null, null), how);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        var photo = bytes.toByteArray();
        var text = new String(photo, StandardCharsets.ISO_8859_1);
        int has = text.split("\u00ff\u00da", -1).length - 1;
        int last = text.lastIndexOf("\u00ff\u00da");
        int table = text.lastIndexOf("\u00ff\u00c4");
        var scan = Arrays.copyOfRange(photo, table > text.lastIndexOf("\u00ff\u00da", last - 1) ? Math.min(table, last) : last, photo.length - 2);
        for (int i = has; i < scans; i++) {
            bytes.writeBytes(scan);
        }
        var all = bytes.toByteArray();                                     // the end is in the middle now: it is moved
        System.arraycopy(all, photo.length, all, photo.length - 2, all.length - photo.length);
        all[all.length - 2] = (byte) 0xff;
        all[all.length - 1] = (byte) 0xd9;
        return all;
    }

    /** A progressive JPEG, black, whose colours are as fine as its brightness: a decoder keeps all of it in memory, 6 bytes a point. */
    public static byte[] fineProgressive(int width, int height) {
        var bytes = new ByteArrayOutputStream();
        var writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        var how = writer.getDefaultWriteParam();
        how.setProgressiveMode(ImageWriteParam.MODE_DEFAULT);
        var image = new BufferedImage(width, height, BufferedImage.TYPE_3BYTE_BGR);
        var about = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(image), how);
        var tree = (IIOMetadataNode) about.getAsTree("javax_imageio_jpeg_image_1.0");
        var brightness = (IIOMetadataNode) tree.getElementsByTagName("componentSpec").item(0);
        brightness.setAttribute("HsamplingFactor", "1");
        brightness.setAttribute("VsamplingFactor", "1");
        try (var out = ImageIO.createImageOutputStream(bytes)) {
            about.setFromTree("javax_imageio_jpeg_image_1.0", tree);
            writer.setOutput(out);
            writer.write(null, new IIOImage(image, null, about), how);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    /** So many entries with names of their own, up to 65,535. */
    public static byte[] exifOf(int first, int entries) {
        var tiff = ByteBuffer.allocate(14 + 12 * entries).put((byte) 'M').put((byte) 'M').putShort((short) 42).putInt(8).putShort((short) entries);
        for (int i = 0; i < entries; i++) {
            tiff.putShort((short) (first + i)).putShort((short) 2).putInt(4).putInt(0x61626300);
        }
        return tiff.array();
    }

    /** A PNG of nothing with so many bytes a point; {@code more}: bytes of picture after its end. */
    public static byte[] blank(int width, int height, int depth, int colours, int bytesAPoint, long more) {
        var header = ByteBuffer.allocate(13).putInt(width).putInt(height).put(new byte[] {(byte) depth, (byte) colours, 0, 0, 0}).array();
        var data = new ByteArrayOutputStream();
        try (var deflater = new Deflater(); var packing = new DeflaterOutputStream(data, deflater, 65_536)) {
            var some = new byte[1 << 20];
            for (long left = height * (1L + (long) width * bytesAPoint) + more; left > 0; left -= some.length) {
                packing.write(some, 0, (int) Math.min(left, some.length));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return join(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'}, chunk("IHDR", header), chunk("IDAT", data.toByteArray()),
                chunk("IEND", new byte[0]));
    }

    /** As somebody would see it: a quarter of it in each colour. */
    public static BufferedImage upright(int width, int height) {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, CORNERS.get((2 * y / height) * 2 + 2 * x / width).getRGB());
            }
        }
        return image;
    }

    /**
     * As a camera stores it that says {@code orientation}. From Exif's own words: on which side of the picture the first row is, and
     * on which the first column.
     */
    public static BufferedImage stored(BufferedImage upright, int orientation) {
        int w = upright.getWidth();
        int h = upright.getHeight();
        boolean side = orientation > 4;
        var stored = new BufferedImage(side ? h : w, side ? w : h, BufferedImage.TYPE_INT_RGB);
        for (int row = 0; row < stored.getHeight(); row++) {
            for (int column = 0; column < stored.getWidth(); column++) {
                stored.setRGB(column, row, switch (orientation) {
                    case 1 -> upright.getRGB(column, row);                            // row 0: top, column 0: left
                    case 2 -> upright.getRGB(w - 1 - column, row);                    // top, right
                    case 3 -> upright.getRGB(w - 1 - column, h - 1 - row);            // bottom, right
                    case 4 -> upright.getRGB(column, h - 1 - row);                    // bottom, left
                    case 5 -> upright.getRGB(row, column);                            // left, top
                    case 6 -> upright.getRGB(w - 1 - row, column);                    // right, top
                    case 7 -> upright.getRGB(w - 1 - row, h - 1 - column);            // right, bottom
                    default -> upright.getRGB(row, h - 1 - column);                   // left, bottom
                });
            }
        }
        return stored;
    }

    public static byte[] written(BufferedImage image, String format) {
        var bytes = new ByteArrayOutputStream();
        try {
            if (!ImageIO.write(image, format, bytes)) {
                throw new IllegalStateException("can't write this as " + format);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    /** Through the image's ffmpeg: nothing in Java writes WebP. */
    public static byte[] webp(BufferedImage image, String... how) {
        var folder = ImageTools.folder("webp");
        try {
            Files.write(folder.resolve("a.png"), written(image, "png"));
            var arguments = new ArrayList<>(List.of("-i", folder.resolve("a.png").toString(), "-c:v", "libwebp"));
            arguments.addAll(List.of(how));
            arguments.add(folder.resolve("a.webp").toString());
            ImageTools.ffmpeg(arguments.toArray(String[]::new));
            return Files.readAllBytes(folder.resolve("a.webp"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A TIFF file within the file: how it was held, what it shows, and where that was. */
    public static byte[] exif(int orientation, ByteOrder order) {
        var tiff = ByteBuffer.allocate(200).order(order);
        tiff.put((order == ByteOrder.BIG_ENDIAN ? "MM" : "II").getBytes(StandardCharsets.US_ASCII)).putShort((short) 42).putInt(8);
        tiff.putShort((short) 3);
        entry(tiff, 0x010e, 2, SECRET.length() + 1, 100);
        tiff.putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) orientation).putShort((short) 0);
        entry(tiff, 0x8825, 4, 1, 50);
        tiff.putInt(0);
        tiff.position(50).putShort((short) 2);                                                   // where: 51 degrees, 30 minutes, 26 seconds north
        entry(tiff, 1, 2, 2, order == ByteOrder.BIG_ENDIAN ? 'N' << 24 : 'N');
        entry(tiff, 2, 5, 3, 130);
        tiff.putInt(0);
        tiff.position(100).put(SECRET.getBytes(StandardCharsets.US_ASCII));
        tiff.position(130);
        for (int number : new int[] {51, 1, 30, 1, 26, 1}) {
            tiff.putInt(number);
        }
        return tiff.array();
    }

    private static void entry(ByteBuffer tiff, int tag, int type, int count, int value) {
        tiff.putShort((short) tag).putShort((short) type).putInt(count).putInt(value);
    }

    public static byte[] xmp() {
        return ("<x:xmpmeta xmlns:x='adobe:ns:meta/'><rdf:Description exif:GPSLatitude='" + SECRET + "'/></x:xmpmeta>")
                .getBytes(StandardCharsets.UTF_8);
    }

    /** With Exif, XMP, a colour profile and a comment, all saying where it was. */
    public static byte[] jpeg(byte[] plain, int orientation) {
        return jpegWith(plain, segment(0xe1, join("Exif\0\0".getBytes(StandardCharsets.US_ASCII), exif(orientation, ByteOrder.BIG_ENDIAN))),
                segment(0xe1, join("http://ns.adobe.com/xap/1.0/\0".getBytes(StandardCharsets.US_ASCII), xmp())),
                segment(0xe2, join("ICC_PROFILE\0\1\1".getBytes(StandardCharsets.ISO_8859_1), profile(SRGB))),
                segment(0xfe, SECRET.getBytes(StandardCharsets.US_ASCII)));
    }

    public static byte[] jpegWith(byte[] plain, byte[]... segments) {
        return join(Arrays.copyOf(plain, 2), join(segments), Arrays.copyOfRange(plain, 2, plain.length));
    }

    public static byte[] segment(int marker, byte[] content) {
        return ByteBuffer.allocate(content.length + 4).put((byte) 0xff).put((byte) marker).putShort((short) (content.length + 2))
                .put(content).array();
    }

    /** The same for a PNG. */
    public static byte[] png(byte[] plain, int orientation) {
        return pngWith(plain, chunk("iCCP", join("profile\0\0".getBytes(StandardCharsets.US_ASCII), packed(profile(SRGB)))),
                chunk("eXIf", exif(orientation, ByteOrder.LITTLE_ENDIAN)),
                chunk("iTXt", join("XML:com.adobe.xmp\0\0\0\0\0".getBytes(StandardCharsets.US_ASCII), xmp())),
                chunk("tEXt", ("Comment\0" + SECRET).getBytes(StandardCharsets.US_ASCII)));
    }

    /** After its header. */
    public static byte[] pngWith(byte[] plain, byte[]... chunks) {
        return join(Arrays.copyOf(plain, 33), join(chunks), Arrays.copyOfRange(plain, 33, plain.length));
    }

    public static byte[] chunk(String name, byte[] content) {
        var chunk = ByteBuffer.allocate(content.length + 12).putInt(content.length).put(name.getBytes(StandardCharsets.US_ASCII)).put(content);
        var sum = new CRC32();
        sum.update(chunk.array(), 4, content.length + 4);
        return chunk.putInt((int) sum.getValue()).array();
    }

    public static byte[] packed(byte[] content) {
        try (var deflater = new Deflater()) {
            deflater.setInput(content);
            deflater.finish();
            var all = new ByteArrayOutputStream();
            var part = new byte[8192];
            while (!deflater.finished()) {
                all.write(part, 0, deflater.deflate(part));
            }
            return all.toByteArray();
        }
    }

    /** The same for a WebP. {@code plain}: one without any of it. */
    public static byte[] webp(byte[] plain, int width, int height, int orientation) {
        var size = ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN).putInt(0x2c);                // has a profile, Exif and XMP
        size.put((byte) (width - 1)).put((byte) (width - 1 >> 8)).put((byte) 0).put((byte) (height - 1)).put((byte) (height - 1 >> 8)).put((byte) 0);
        return riff(riffChunk("VP8X", size.array()), riffChunk("ICCP", profile(SRGB)), Arrays.copyOfRange(plain, 12, plain.length),
                riffChunk("EXIF", exif(orientation, ByteOrder.LITTLE_ENDIAN)), riffChunk("XMP ", xmp()));
    }

    public static byte[] riff(byte[]... chunks) {
        var all = join(chunks);
        return ByteBuffer.allocate(all.length + 12).order(ByteOrder.LITTLE_ENDIAN).put("RIFF".getBytes(StandardCharsets.US_ASCII))
                .putInt(all.length + 4).put("WEBP".getBytes(StandardCharsets.US_ASCII)).put(all).array();
    }

    public static byte[] riffChunk(String name, byte[] content) {
        return ByteBuffer.allocate(8 + content.length + content.length % 2).order(ByteOrder.LITTLE_ENDIAN)
                .put(name.getBytes(StandardCharsets.US_ASCII)).putInt(content.length).put(content).array();
    }

    /** Red, green and blue as a profile has them. */
    public static final double[][] SRGB = {{0.4361, 0.2225, 0.0139}, {0.3851, 0.7169, 0.0971}, {0.1431, 0.0606, 0.7141}};
    public static final double[][] DISPLAY_P3 = {{0.5151, 0.2412, -0.0011}, {0.2920, 0.6922, 0.0419}, {0.1571, 0.0666, 0.7841}};

    /** What a reader needs of a colour profile (ICC.1), with {@link #SECRET} as its name. */
    public static byte[] profile(double[][] colours) {
        var names = List.of("rXYZ", "gXYZ", "bXYZ", "desc");
        var profile = ByteBuffer.allocate(128 + 4 + 12 * 4 + 20 * 3 + 40);
        profile.putInt(profile.capacity()).position(12);
        profile.put("mntrRGB XYZ ".getBytes(StandardCharsets.US_ASCII)).position(36);
        profile.put("acsp".getBytes(StandardCharsets.US_ASCII)).position(128).putInt(4);
        for (int i = 0; i < 4; i++) {
            profile.put(names.get(i).getBytes(StandardCharsets.US_ASCII)).putInt(180 + 20 * i).putInt(i < 3 ? 20 : 40);
        }
        for (var colour : colours) {
            profile.put("XYZ ".getBytes(StandardCharsets.US_ASCII)).putInt(0);
            for (double part : colour) {
                profile.putInt((int) Math.round(part * 65536));
            }
        }
        profile.put("text".getBytes(StandardCharsets.US_ASCII)).putInt(0).put(SECRET.getBytes(StandardCharsets.US_ASCII));
        return profile.array();
    }

    public static byte[] join(byte[]... parts) {
        var all = new ByteArrayOutputStream();
        for (var part : parts) {
            all.writeBytes(part);
        }
        return all.toByteArray();
    }
}
