package com.engineeringwithspringboot.showcase.instagram.processing.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.instagram.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.instagram.processing.support.ImageTools;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Photos;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.IndexColorModel;
import java.awt.image.Raster;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** From a photo as somebody's camera or program wrote it to all that is published of it, with the image's own ffmpeg. */
class PhotoMakerTest {

    private SimpleMeterRegistry meters;
    private PhotoMaker maker;
    private Path folder;

    @BeforeEach
    void start() {
        folder = ImageTools.folder("photo");
        meters = new SimpleMeterRegistry();
        maker = new PhotoMaker(new Tools(new ProcessingProperties(null, null, null, null, null, ImageTools.settings(folder)), meters));
    }

    private PictureFiles make(byte[] photo) throws IOException {
        return maker.make(Files.write(folder.resolve("source"), photo));
    }

    private void refused(Reason reason, byte[] photo) {
        assertThatThrownBy(() -> make(photo)).isInstanceOfSatisfying(Unusable.class, e -> assertThat(e.reason()).isEqualTo(reason));
    }

    /** ffmpeg was started on a photo. */
    private boolean decoded() {
        return meters.find("media.processes").tag("what", "photo").timer() != null;
    }

    static Stream<Arguments> eightWaysInEachFormat() {
        return Stream.of("jpeg", "png", "webp").flatMap(f -> IntStream.rangeClosed(1, 8).mapToObj(o -> Arguments.of(f, o)));
    }

    /** New things 1 and 2 of J1: upright, in every size, and with nothing in it but the picture. */
    @ParameterizedTest(name = "{0}, orientation {1}")
    @MethodSource("eightWaysInEachFormat")
    void uprightAndWithNothingButThePicture(String format, int orientation) throws IOException {
        var stored = Photos.stored(Photos.upright(900, 600), orientation);
        var photo = switch (format) {
            case "jpeg" -> Photos.jpeg(Photos.written(stored, "jpg"), orientation);
            case "png" -> Photos.png(Photos.written(stored, "png"), orientation);
            default -> Photos.webp(Photos.webp(stored), stored.getWidth(), stored.getHeight(), orientation);
        };
        assertThat(text(photo)).as("there is something to lose").contains(Photos.SECRET);

        var made = make(photo);

        assertThat(made.pictures()).extracting(p -> p.width() + "x" + p.height()).containsExactly("320x214", "640x426", "900x600");
        for (var picture : made.pictures()) {
            for (var name : List.of(picture.jpeg(), picture.webp())) {
                var file = folder.resolve(name);
                hasNothingButThePicture(Files.readAllBytes(file));
                var seen = ImageTools.look(file);
                assertThat(seen.getWidth()).isEqualTo(picture.width());
                assertThat(seen.getHeight()).isEqualTo(picture.height());
                hasItsCorners(name, seen);
            }
        }
        var preview = preview(made);
        assertThat(preview.getWidth()).isEqualTo(24);
        assertThat(preview.getHeight()).isEqualTo(16);
        hasItsCorners("the preview", preview);
    }

    static void hasItsCorners(String what, BufferedImage image) {
        int w = image.getWidth();
        int h = image.getHeight();
        var seen = List.of(image.getRGB(w / 8, h / 8), image.getRGB(w - 1 - w / 8, h / 8), image.getRGB(w / 8, h - 1 - h / 8),
                image.getRGB(w - 1 - w / 8, h - 1 - h / 8));
        for (int i = 0; i < 4; i++) {
            near(what + ", corner " + i, new Color(seen.get(i)), Photos.CORNERS.get(i), 12);
        }
    }

    private static void near(String what, Color seen, Color expected, int by) {
        assertThat(Math.max(Math.abs(seen.getRed() - expected.getRed()), Math.max(Math.abs(seen.getGreen() - expected.getGreen()),
                Math.abs(seen.getBlue() - expected.getBlue())))).as("%s: %s instead of %s", what, seen, expected).isLessThanOrEqualTo(by);
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    /** By what the file consists of, not only by words in it. */
    static void hasNothingButThePicture(byte[] file) {
        assertThat(text(file)).doesNotContain(Photos.SECRET, "Exif", "GPS", "http:", "ICC_PROFILE", "ICCP", "Lav");
        var parts = new ArrayList<String>();
        if (text(file).startsWith("RIFF")) {
            for (int at = 12; at < file.length; ) {
                parts.add(text(file).substring(at, at + 4));
                int length = Integer.reverseBytes(ByteBuffer.wrap(file).getInt(at + 4));
                at += 8 + length + length % 2;
            }
            assertThat(parts).containsExactly("VP8 ");
            return;
        }
        for (int at = 2; (file[at + 1] & 0xff) != 0xda; at += 2 + (ByteBuffer.wrap(file).getShort(at + 2) & 0xffff)) {
            parts.add(Integer.toHexString(file[at + 1] & 0xff));
        }
        assertThat(parts).as("JFIF, tables and the frame: no e1, e2, fe").isSubsetOf("e0", "db", "c0", "c4").contains("c0");
    }

    private BufferedImage preview(PictureFiles made) throws IOException {
        assertThat(made.preview()).startsWith("data:image/webp;base64,").hasSizeLessThanOrEqualTo(1024);
        var bytes = Base64.getDecoder().decode(made.preview().substring("data:image/webp;base64,".length()));
        hasNothingButThePicture(bytes);
        return ImageTools.look(Files.write(folder.resolve("preview.webp"), bytes));
    }

    /** The preview of a picture that can't be packed: it has to fit all the same. */
    @Test
    void thePreviewOfNoiseFitsToo() throws IOException {
        var random = new Random(7);
        var noise = new BufferedImage(48, 48, BufferedImage.TYPE_INT_RGB);
        for (int i = 0; i < 48 * 48; i++) {
            noise.setRGB(i % 48, i / 48, random.nextInt());
        }
        var large = new BufferedImage(1200, 1200, BufferedImage.TYPE_INT_RGB);
        large.createGraphics().drawImage(noise, 0, 0, 1200, 1200, null);
        assertThat(preview(make(Photos.written(large, "png"))).getWidth()).isIn(16, 24);
    }

    /** As print shops' programs write it: ink instead of light, and the other way round. */
    @Test
    void inksBecomeColours() throws IOException {
        var ink = Raster.createInterleavedRaster(DataBuffer.TYPE_BYTE, 400, 300, 4, null);
        for (int y = 0; y < 300; y++) {
            for (int x = 0; x < 400; x++) {
                ink.setPixel(x, y, x < 200 ? new int[] {255, 55, 55, 255} : new int[] {255, 255, 255, 128});       // no cyan, much of the rest; half black
            }
        }
        var bytes = new ByteArrayOutputStream();
        var writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (var out = ImageIO.createImageOutputStream(bytes)) {
            writer.setOutput(out);
            writer.write(null, new IIOImage(ink, null, null), null);
        }
        var adobe = Photos.jpegWith(bytes.toByteArray(), Photos.segment(0xee, new byte[] {'A', 'd', 'o', 'b', 'e', 0, 100, 0, 0, 0, 0, 0}));
        var made = make(adobe);
        for (var name : List.of("400.jpg", "400.webp")) {
            var seen = ImageTools.look(folder.resolve(name));
            near("red in " + name, new Color(seen.getRGB(50, 150)), new Color(255, 55, 55), 12);
            near("grey in " + name, new Color(seen.getRGB(350, 150)), new Color(128, 128, 128), 12);
        }
        assertThat(made.pictures()).hasSize(2);
    }

    @Test
    void sixteenBitsBecomeEight() throws IOException {
        for (int bands : new int[] {1, 3, 4}) {
            var deep = new ComponentColorModel(java.awt.color.ColorSpace.getInstance(bands == 1 ? java.awt.color.ColorSpace.CS_GRAY
                    : java.awt.color.ColorSpace.CS_sRGB), bands == 4, false, bands == 4 ? 3 : 1, DataBuffer.TYPE_USHORT);
            var raster = deep.createCompatibleWritableRaster(400, 300);
            for (int i = 0; i < 400 * 300; i++) {
                int[] point = {0x3000 + 0x8000 * (i % 400 / 200), 0x6000, 0xa000, 0xffff};
                raster.setPixel(i % 400, i / 400, Arrays.copyOf(point, bands));
            }
            make(Photos.written(new BufferedImage(deep, raster, false, null), "png"));
            var seen = ImageTools.look(folder.resolve("400.webp"));
            near(bands + " bands, left", new Color(seen.getRGB(50, 150)), bands == 1 ? new Color(0x30, 0x30, 0x30) : new Color(0x30, 0x60, 0xa0), 6);
            near(bands + " bands, right", new Color(seen.getRGB(350, 150)), bands == 1 ? new Color(0xb0, 0xb0, 0xb0) : new Color(0xb0, 0x60, 0xa0), 6);
        }
    }

    /** A red disc on nothing, and that nothing is black, as in most files: it must not show, nor get into the disc's edge. */
    private static BufferedImage disc(int size) {
        var image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (Math.hypot(x - size / 2.0, y - size / 2.0) < size / 3.0) {
                    image.setRGB(x, y, 0xffff0000);
                }
            }
        }
        return image;
    }

    private static final Map<String, BufferedImage> ON_WHITE = new HashMap<>();

    /** The same disc, red on white from the start: what is transparent has to come out like that, edge and all. */
    private BufferedImage onWhite(String name) {
        return ON_WHITE.computeIfAbsent(name, n -> {
            var image = new BufferedImage(1500, 1500, BufferedImage.TYPE_INT_RGB);
            image.createGraphics().drawImage(disc(1500), 0, 0, Color.WHITE, null);
            var other = ImageTools.folder("white");
            try {
                maker.make(Files.write(other.resolve("source"), Photos.written(image, "png")));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return ImageTools.look(other.resolve(n));
        });
    }

    private void isRedOnWhite(String name) {
        var seen = ImageTools.look(folder.resolve(name));
        var expected = onWhite(name);
        int size = seen.getWidth();
        near(name + ", the ground", new Color(seen.getRGB(2, 2)), Color.WHITE, 4);
        near(name + ", the disc", new Color(seen.getRGB(size / 2, size / 2)), Color.RED, 8);
        // Packing moves single points a little, either way. A dark edge is darker all along.
        var edge = IntStream.range(0, size * size).filter(i -> Math.abs(new Color(expected.getRGB(i % size, i / size)).getGreen() - 128) < 90).toArray();
        double darker = Arrays.stream(edge).map(i -> new Color(expected.getRGB(i % size, i / size)).getRed() - new Color(seen.getRGB(i % size, i / size)).getRed())
                .average().orElseThrow();
        assertThat(darker).as("%s: its edge, %s points, is darker by", name, edge.length).isLessThan(4);
    }

    @Test
    void whatIsTransparentBecomesWhite() throws IOException {
        make(Photos.written(disc(1500), "png"));
        for (var name : List.of("320.jpg", "320.webp", "1080.jpg", "1080.webp")) {
            isRedOnWhite(name);
        }
        for (var how : List.of(new String[] {"-lossless", "1"}, new String[] {"-quality", "90"})) {
            make(Photos.webp(disc(1500), how));
            isRedOnWhite("320.jpg");
            isRedOnWhite("1080.webp");
        }
    }

    /** Few colours, one of which is none: only a list of its own says so. */
    @Test
    void aPaletteWithAHoleInIt() throws IOException {
        var palette = new IndexColorModel(8, 2, new byte[] {0, (byte) 255}, new byte[] {0, 0}, new byte[] {0, 0}, 0);
        var image = new BufferedImage(1500, 1500, BufferedImage.TYPE_BYTE_INDEXED, palette);
        image.createGraphics().drawImage(disc(1500), 0, 0, null);
        var photo = Photos.written(image, "png");
        assertThat(text(photo)).contains("tRNS", "PLTE");
        make(photo);
        isRedOnWhite("1080.jpg");
    }

    /** As much as may be: 50 megapixels, and there isn't the memory to take the whole of it as it is. */
    @Test
    void aVeryLargeTransparentOneToo() throws IOException {
        var source = folder.resolve("disc.png");
        Files.write(source, Photos.written(disc(1000), "png"));
        ImageTools.ffmpeg("-i", source.toString(), "-vf", "scale=7155:7155:flags=neighbor", "-frames:v", "1", folder.resolve("large.png").toString());
        make(Files.readAllBytes(folder.resolve("large.png")));
        var seen = ImageTools.look(folder.resolve("1080.webp"));             // its disc isn't quite the same: its edge has steps of seven points
        near("the ground", new Color(seen.getRGB(2, 2)), Color.WHITE, 4);
        near("the disc", new Color(seen.getRGB(540, 540)), Color.RED, 8);
        assertThat(IntStream.range(0, 1080).map(x -> new Color(seen.getRGB(x, 540)).getRed()).min().orElseThrow()).as("no dark edge").isGreaterThan(160);
    }

    @Test
    void anAnimatedPngGivesItsFirstPicture() throws IOException {
        var film = folder.resolve("film.png");
        ImageTools.ffmpeg("-f", "lavfi", "-i", "color=red:s=400x300:r=5:d=1", "-f", "lavfi", "-i", "color=blue:s=400x300:r=5:d=1",
                "-filter_complex", "concat", "-f", "apng", "-plays", "0", film.toString());
        assertThat(text(Files.readAllBytes(film))).contains("acTL", "fdAT");
        make(Files.readAllBytes(film));
        near("the first", new Color(ImageTools.look(folder.resolve("400.webp")).getRGB(200, 150)), Color.RED, 8);
    }

    @Test
    void anAnimatedWebpIsRefused() throws IOException {
        var film = folder.resolve("film.webp");
        ImageTools.ffmpeg("-f", "lavfi", "-i", "testsrc=s=400x300:r=5:d=1", "-c:v", "libwebp_anim", film.toString());
        assertThat(text(Files.readAllBytes(film))).contains("ANIM");
        refused(Reason.NOT_A_PHOTO, Files.readAllBytes(film));
        assertThat(decoded()).isFalse();
    }

    /** An iPhone's colours: what it calls (200, 100, 50) is a stronger orange than sRGB's. Expected: by the book, in linear light. */
    @Test
    void displayP3BecomesSrgb() throws IOException {
        var orange = new BufferedImage(400, 300, BufferedImage.TYPE_INT_RGB);
        orange.setRGB(0, 0, 400, 300, IntStream.generate(() -> 0xc86432).limit(400 * 300).toArray(), 0, 400);
        var expected = fromP3(200, 100, 50);
        assertThat(expected.getRed()).as("it makes a difference").isGreaterThan(210);
        var p3 = Photos.profile(Photos.DISPLAY_P3);
        var png = Photos.pngWith(Photos.written(orange, "png"), Photos.chunk("iCCP", Photos.join("P3\0\0".getBytes(StandardCharsets.US_ASCII), Photos.packed(p3))));
        var jpeg = Photos.jpegWith(Photos.written(orange, "jpg"), Photos.segment(0xe2, Photos.join("ICC_PROFILE\0\1\1".getBytes(StandardCharsets.ISO_8859_1), p3)));
        for (var photo : List.of(png, jpeg)) {
            make(photo);
            near("converted", new Color(ImageTools.look(folder.resolve("400.webp")).getRGB(200, 150)), expected, 4);
            near("converted", new Color(ImageTools.look(folder.resolve("400.jpg")).getRGB(200, 150)), expected, 4);
        }
        make(Photos.jpeg(Photos.written(orange, "jpg"), 1));
        near("sRGB stays as it is", new Color(ImageTools.look(folder.resolve("400.webp")).getRGB(200, 150)), new Color(200, 100, 50), 4);
    }

    private static Color fromP3(int... rgb) {
        double[] light = Arrays.stream(rgb).mapToDouble(v -> v / 255.0 <= 0.04045 ? v / 255.0 / 12.92 : Math.pow((v / 255.0 + 0.055) / 1.055, 2.4)).toArray();
        double[][] matrix = {{1.2249, -0.2247, 0}, {-0.0420, 1.0419, 0}, {-0.0197, -0.0786, 1.0979}};       // P3 to sRGB, both in the light of D65
        int[] out = new int[3];
        for (int i = 0; i < 3; i++) {
            double v = Math.clamp(matrix[i][0] * light[0] + matrix[i][1] * light[1] + matrix[i][2] * light[2], 0, 1);
            out[i] = (int) Math.round(255 * (v <= 0.0031308 ? 12.92 * v : 1.055 * Math.pow(v, 1 / 2.4) - 0.055));
        }
        return new Color(out[0], out[1], out[2]);
    }

    private static byte[] jpeg(BufferedImage image, boolean progressive) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        var how = writer.getDefaultWriteParam();
        how.setProgressiveMode(progressive ? ImageWriteParam.MODE_DEFAULT : ImageWriteParam.MODE_DISABLED);
        try (var out = ImageIO.createImageOutputStream(bytes)) {
            writer.setOutput(out);
            writer.write(null, new IIOImage(image, null, null), how);
        }
        return bytes.toByteArray();
    }

    /** Not published with a grey half. */
    @ParameterizedTest
    @ValueSource(strings = {"jpeg", "progressive", "png", "webp"})
    void whatWasCutOffIsDamaged(String format) throws IOException {
        var image = Photos.upright(900, 600);
        var whole = switch (format) {
            case "jpeg" -> Photos.jpeg(jpeg(image, false), 1);
            case "progressive" -> Photos.jpeg(jpeg(image, true), 1);
            case "png" -> Photos.png(Photos.written(image, "png"), 1);
            default -> Photos.webp(Photos.webp(image), 900, 600, 1);
        };
        make(whole);
        for (double share : new double[] {0.05, 0.5, 0.9}) {
            refused(Reason.DAMAGED, Arrays.copyOf(whole, (int) (whole.length * share)));
        }
        refused(Reason.DAMAGED, Arrays.copyOf(whole, whole.length - 3));
        make(Photos.join(whole, new byte[5000]));                            // a phone's short film after the photo, or nothing: not our concern
    }

    @Test
    void noiseInTheMiddleIsDamagedToo() throws IOException {
        var whole = Photos.written(Photos.upright(900, 600), "png");
        new Random(7).ints(200).forEach(new java.util.function.IntConsumer() {

            private int at = whole.length / 2;

            @Override
            public void accept(int noise) {
                whole[at++] = (byte) noise;
            }
        });
        refused(Reason.DAMAGED, whole);
    }

    /** They say how large they are at their begin. Nobody has to unpack 400 million points to find out. */
    @Test
    void anEnormousPictureIsRefusedWithoutDecodingIt() throws IOException {
        refused(Reason.PICTURE_TOO_LARGE, Photos.enormous(20_000, 20_000));
        refused(Reason.PICTURE_TOO_LARGE, sized(Photos.written(Photos.upright(64, 64), "png"), Integer.MAX_VALUE, Integer.MAX_VALUE));
        refused(Reason.PICTURE_TOO_LARGE, sized(Photos.written(Photos.upright(64, 64), "jpg"), 20_000, 20_000));
        refused(Reason.PICTURE_TOO_LARGE, sized(Photos.written(Photos.upright(64, 64), "png"), 16_001, 10));
        refused(Reason.PICTURE_TOO_LARGE, sized(Photos.written(Photos.upright(64, 64), "png"), 8_000, 6_401));
        refused(Reason.PICTURE_TOO_LARGE, Arrays.copyOf(sized(Photos.written(Photos.upright(64, 64), "jpg"), 20_000, 20_000), 700));
        refused(Reason.PICTURE_TOO_LARGE, Photos.riff(Photos.riffChunk("VP8L", new byte[] {0x2f, -1, -1, -1, 0x0f, 0, 0, 0})));
        assertThat(decoded()).isFalse();
    }

    /** A photo has one. With two, the second may say something else; with two thousand, each makes the decoder begin afresh. */
    @Test
    void aSecondHeaderIsNoPhotos() throws IOException {
        var large = sized(Photos.written(Photos.upright(64, 64), "jpg"), 20_000, 20_000);
        var small = Photos.segment(0xc0, new byte[] {8, 0, 64, 0, 64, 3, 1, 0x22, 0, 2, 0x11, 1, 3, 0x11, 1});
        refused(Reason.DAMAGED, Photos.jpegWith(large, small));
        assertThat(decoded()).isFalse();
    }

    /** Each pass costs a hundred bytes and a walk over the whole picture. Honest photos have about ten. */
    @Test
    void moreScansThanAnybodyNeeds() throws IOException {
        refused(Reason.TOO_DEMANDING, Photos.manyScans(640, 480, 201));
        assertThat(decoded()).isFalse();
        make(Photos.manyScans(640, 480, 200));
    }

    /** ffmpeg unpacks all there is, also what comes after the picture's last row: 1 KB of file is 1 MB of it. */
    @Test
    void aPngThatGoesOnAfterItsEnd() throws IOException {
        refused(Reason.TOO_DEMANDING, Photos.blank(400, 300, 8, 2, 3, 2_000_000_000L));
        assertThat(decoded()).isFalse();
        make(Photos.blank(400, 300, 8, 2, 3, 100_000));
    }

    /** What a photo says about itself never reaches ffmpeg, which compares each word with all before it: hundreds of thousands take minutes. */
    @ParameterizedTest
    @ValueSource(strings = {"texts", "packed texts", "exif in jpeg", "exif in webp"})
    void wordsWithoutEndCostNothing(String what) throws IOException {
        var image = Photos.upright(400, 300);
        make(switch (what) {
            case "texts" -> Photos.pngWith(Photos.written(image, "png"), IntStream.range(0, 300_000)
                    .mapToObj(i -> Photos.chunk("tEXt", ("k" + i + "\0v").getBytes(StandardCharsets.US_ASCII))).toArray(byte[][]::new));
            case "packed texts" -> {
                var text = Photos.chunk("zTXt", Photos.join("Comment\0\0".getBytes(StandardCharsets.US_ASCII), Photos.packed(new byte[16_000_000])));
                yield Photos.pngWith(Photos.written(image, "png"), Stream.generate(() -> text).limit(450).toArray(byte[][]::new));
            }
            case "exif in jpeg" -> Photos.jpegWith(Photos.written(image, "jpg"), IntStream.range(0, 110).mapToObj(i -> Photos.segment(0xe1,
                    Photos.join("Exif\0\0".getBytes(StandardCharsets.US_ASCII), Photos.exifOf(i * 5_400, 5_400)))).toArray(byte[][]::new));
            default -> {
                var plain = Photos.webp(image);
                yield Photos.riff(Photos.riffChunk("VP8X", new byte[] {8, 0, 0, 0, (byte) 143, 1, 0, 43, 1, 0}), Arrays.copyOfRange(plain, 12, plain.length),
                        Photos.riffChunk("EXIF", Photos.exifOf(0, 65_000)));
            }
        });
        assertThat(meters.find("media.processes").tag("what", "photo").timer().max(java.util.concurrent.TimeUnit.SECONDS)).isLessThan(5);
    }

    /** 50 megapixels with 16 bits a colour: as such fine, but more than ffmpeg may have. */
    @Test
    void whatNeedsMoreMemoryThanThereIs() throws IOException {
        refused(Reason.TOO_DEMANDING, Photos.blank(8000, 6400, 16, 6, 8, 0));
    }

    private static byte[] sized(byte[] photo, int width, int height) {
        var bytes = ByteBuffer.wrap(photo.clone());
        if (photo[0] == (byte) 0x89) {
            return bytes.putInt(16, width).putInt(20, height).array();
        }
        int frame = text(photo).indexOf("\u00ff\u00c0");
        return bytes.putShort(frame + 5, (short) height).putShort(frame + 7, (short) width).array();
    }

    @Test
    void whatIsntAPhotoIsRefusedByItsFirstBytes() throws IOException {
        refused(Reason.NOT_A_PHOTO, "This is only a text, whatever its name says.\n".repeat(100).getBytes(StandardCharsets.UTF_8));
        refused(Reason.NOT_A_PHOTO, new byte[0]);
        refused(Reason.NOT_A_PHOTO, "GIF89a and so on".getBytes(StandardCharsets.US_ASCII));
        refused(Reason.NOT_A_PHOTO, "<svg xmlns='http://www.w3.org/2000/svg'><image href='http://post-service/'/></svg>".getBytes(StandardCharsets.US_ASCII));
        refused(Reason.NOT_A_PHOTO, branded("isom", "iso2", "avc1", "mp41"));
        refused(Reason.NOT_A_PHOTO, branded("avif", "mif1", "miaf"));
        refused(Reason.HEIC, branded("heic", "mif1"));
        refused(Reason.HEIC, branded("mif1", "miaf", "heic"));
        refused(Reason.HEIC, branded("msf1", "hevc"));
        ImageTools.ffmpeg("-f", "lavfi", "-i", "testsrc=s=320x180:d=1", "-c:v", "libx264", "-pix_fmt", "yuv420p", folder.resolve("film.mp4").toString());
        refused(Reason.NOT_A_PHOTO, Files.readAllBytes(folder.resolve("film.mp4")));
        refused(Reason.NOT_A_PHOTO, Photos.join(new byte[] {-1, -40, -1}, "only the begin of one".getBytes(StandardCharsets.US_ASCII)));
        assertThat(decoded()).isFalse();
    }

    private static byte[] branded(String own, String... others) {
        var text = own + "\0\0\0\0" + String.join("", others);
        return Photos.join(ByteBuffer.allocate(4).putInt(8 + text.length()).array(), ("ftyp" + text).getBytes(StandardCharsets.US_ASCII), new byte[1000]);
    }

    /** 50 MB of nothing in 50 KB of profile: read as far as a real one goes. */
    @Test
    void aProfileThatNeverEndsIsNoTrouble() throws IOException {
        var photo = Photos.pngWith(Photos.written(Photos.upright(64, 64), "png"),
                Photos.chunk("iCCP", Photos.join("x\0\0".getBytes(StandardCharsets.US_ASCII), Photos.packed(new byte[50_000_000]))));
        assertThat(Photo.read(Files.write(folder.resolve("source"), photo)).wide()).isFalse();
    }

    @Test
    void whatCantBeReadOfTheExifIsNoReasonToRefuseIt() throws IOException {
        var plain = Photos.written(Photos.upright(64, 48), "jpg");
        for (var exif : List.of("Exif\0\0", "Exif\0\0MM\0*\377\377\377\377", "Exif\0\0II*\0\10\0\0\0\377\377")) {
            var photo = Photos.jpegWith(plain, Photos.segment(0xe1, exif.getBytes(StandardCharsets.ISO_8859_1)));
            assertThat(Photo.read(Files.write(folder.resolve("source"), photo)).orientation()).isEqualTo(1);
        }
    }

    /** Smaller than the smallest size: as it is, never enlarged. */
    @Test
    void aTinyPhoto() throws IOException {
        var made = make(Photos.written(Photos.upright(1, 1), "png"));
        assertThat(made.pictures()).extracting(PictureFiles.Picture::jpeg).containsExactly("2.jpg");
        assertThat(made.pictures().getFirst().height()).isEqualTo(2);
    }
}
