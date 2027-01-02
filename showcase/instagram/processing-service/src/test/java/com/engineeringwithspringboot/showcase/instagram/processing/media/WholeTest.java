package com.engineeringwithspringboot.showcase.instagram.processing.media;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.instagram.processing.support.OurFault;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The disk may be full after any byte, also right between two boxes. */
class WholeTest {

    private static final byte[] BEGIN = box("styp", new byte[16]);
    private static final byte[] LIST = box("moof", box("traf", box("trun", ByteBuffer.allocate(8).putInt(4, 100).array())));
    private static final byte[] MEDIA = box("mdat", new byte[500]);

    @TempDir
    Path folder;

    @Test
    void countsWhatIsInAWholePiece() throws IOException {
        assertThat(Whole.mp4(file(BEGIN, LIST, MEDIA))).isEqualTo(100);
        assertThat(Whole.mp4(file(BEGIN, LIST, MEDIA, LIST, MEDIA))).isEqualTo(200);
        assertThat(Whole.mp4(file(BEGIN))).as("nothing is in it, and it says so").isZero();
    }

    @Test
    void aPieceThatEndsBeforeItsMediaIsCutShort() throws IOException {
        for (var file : new Path[] {file(BEGIN, LIST), file(BEGIN, LIST, MEDIA, LIST), file(BEGIN, LIST, box("mdat", new byte[0]))}) {
            assertThatThrownBy(() -> Whole.mp4(file)).isInstanceOf(OurFault.class);
        }
    }

    private Path file(byte[]... boxes) throws IOException {
        var file = Files.createTempFile(folder, "piece", ".m4s");
        Files.write(file, join(boxes));
        return file;
    }

    private static byte[] box(String type, byte[]... inside) {
        var content = join(inside);
        return ByteBuffer.allocate(8 + content.length).putInt(8 + content.length).put(type.getBytes(US_ASCII)).put(content).array();
    }

    private static byte[] join(byte[]... parts) {
        var all = new java.io.ByteArrayOutputStream();
        for (var part : parts) {
            all.writeBytes(part);
        }
        return all.toByteArray();
    }
}
