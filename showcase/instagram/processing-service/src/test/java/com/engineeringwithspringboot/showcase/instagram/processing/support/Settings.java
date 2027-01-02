package com.engineeringwithspringboot.showcase.instagram.processing.support;

import com.engineeringwithspringboot.showcase.instagram.processing.ProcessingProperties;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.util.unit.DataSize;

/** Settings for classes that are tried without the service around them. */
public final class Settings {

    private Settings() {
    }

    /** With the longest video 10 minutes long. */
    public static ProcessingProperties with(ProcessingProperties.Media media) {
        return new ProcessingProperties(null, null, null, null,
                new ProcessingProperties.Limits(DataSize.ofMegabytes(8), DataSize.ofMegabytes(200), Duration.ofMinutes(10)), media);
    }

    /** This machine's ffmpeg, without limits: those need Linux. */
    public static ProcessingProperties.Media here(Path workDir) {
        return new ProcessingProperties.Media(workDir, Films.tool("ffmpeg"), Films.tool("ffprobe"), "", "");
    }
}
