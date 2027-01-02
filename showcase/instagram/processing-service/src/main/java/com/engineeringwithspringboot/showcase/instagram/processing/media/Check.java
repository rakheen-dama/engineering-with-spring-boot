package com.engineeringwithspringboot.showcase.instagram.processing.media;

import com.engineeringwithspringboot.showcase.instagram.processing.ProcessingProperties;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Looks at an uploaded video before anything is done with it: is it a video, and one we take? (youtube/docs-media.md, step 1) */
@Component
public class Check {

    private static final String WHAT = "format=format_name,duration"
            + ":stream=index,codec_type,codec_name,width,height,sample_aspect_ratio,avg_frame_rate,r_frame_rate,duration"
            + ":stream_disposition=attached_pic:stream_side_data=rotation";
    private static final int WIDEST = 16_000;            // whatever shape a file says its points have
    static final String TOO_LARGE = "exceeds specified max pixel count";
    private static final Ratio THIRTY = Ratio.of(30);
    private static final Ratio FASTEST = Ratio.parse("30.1");
    private static final Ratio SLOWEST = Ratio.of(1);

    private final Tools tools;
    private final JsonMapper json;
    private final Duration maxLength;

    Check(Tools tools, JsonMapper json, ProcessingProperties properties) {
        this.tools = tools;
        this.json = json;
        this.maxLength = properties.limits().videoLength();
    }

    /** @throws Unusable when it isn't */
    public Source look(Path file) {
        var format = Format.of(file);
        if (!format.video()) {
            throw new Unusable(Reason.NOT_A_VIDEO);
        }
        var arguments = new ArrayList<>(Tools.openAnySize(format));
        arguments.addAll(List.of("-of", "json", "-show_entries", WHAT, file.toString()));
        try {
            var found = tools.ffprobe("check", Tools.limits(Duration.ofSeconds(30), 20 * Limits.MB), arguments, Tools::text);
            return judge(format, json.readTree(found), maxLength);
        } catch (Tools.Failed e) {
            throw e.said(TOO_LARGE) ? new Unusable(Reason.PICTURE_TOO_LARGE)
                    : e.as(Reason.NOT_A_VIDEO);
        } catch (JacksonException e) {
            throw new Unusable(Reason.NOT_A_VIDEO);
        }
    }

    static Source judge(Format format, JsonNode file, Duration maxLength) {
        JsonNode picture = null;
        JsonNode sound = null;
        for (var stream : file.path("streams")) {
            var type = stream.path("codec_type").asString("");
            if (picture == null && type.equals("video")
                    && stream.path("disposition").path("attached_pic").asInt(0) == 0) {
                picture = stream;
            } else if (sound == null && type.equals("audio")
                    && !stream.path("codec_name").asString("unknown").equals("unknown")) {
                sound = stream;
            }
        }
        if (picture == null) {
            throw new Unusable(Reason.NO_PICTURE);
        }
        int width = picture.path("width").asInt(0);
        int height = picture.path("height").asInt(0);
        if (width < 1 || height < 1) {
            throw new Unusable(Reason.NOT_A_VIDEO);
        }
        if (Math.max(width, height) > 1920 || Math.min(width, height) > 1080) {
            throw new Unusable(Reason.PICTURE_TOO_LARGE);
        }
        if (tooLong(file.path("format").path("duration").asString("0"), maxLength)) {
            throw new Unusable(Reason.TOO_LONG);
        }
        var average = rate(picture.path("avg_frame_rate").asString(""));
        var real = rate(picture.path("r_frame_rate").asString(""));
        boolean steady = average.compareTo(SLOWEST) >= 0 && real.compareTo(SLOWEST) >= 0
                && difference(average.by(real), Ratio.of(1)).compareTo(Ratio.of(1, 500)) <= 0;
        var published = steady ? real : THIRTY;        // at a rate that varies, gaps are filled by showing a picture longer
        while (published.compareTo(FASTEST) > 0) {
            published = published.times(Ratio.of(1, 2));
        }
        int rotation = rotation(picture);
        double shownWidth = width * shape(picture.path("sample_aspect_ratio").asString("1:1"));
        boolean onItsSide = rotation % 180 != 0;
        int shown = Math.clamp(Math.round(shownWidth), 1, WIDEST);
        return new Source(format, onItsSide ? height : shown, onItsSide ? shown : height,
                picture.path("index").asInt(0), sound == null ? null : sound.path("index").asInt(0),
                steady ? Ratio.of(1).by(real) : Ratio.of(1, 30), published,
                declared(file, picture, sound), rotation,
                onItsSide ? Quality.of(height, shownWidth) : Quality.of(shownWidth, height));
    }

    /** The file may not say, or lie; cutting looks again. */
    private static boolean tooLong(String seconds, Duration maxLength) {
        try {
            return Double.parseDouble(seconds) > seconds(maxLength);
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** What it says about the picture and the sound that we take; only if it says nothing, about the file. */
    private static Double declared(JsonNode file, JsonNode picture, JsonNode sound) {
        double longest = Math.max(seconds(picture), sound == null ? 0 : seconds(sound));
        double any = longest > 0 ? longest : seconds(file.path("format"));
        return any > 0 ? any : null;
    }

    private static double seconds(JsonNode described) {
        var text = described.path("duration").asString("");
        return text.matches("[0-9]{1,9}(\\.[0-9]+)?") ? Double.parseDouble(text) : 0;
    }

    /** Half a second more than the limit: the last picture and the end of the sound never agree exactly. */
    static double seconds(Duration maxLength) {
        return maxLength.toMillis() / 1000.0 + 0.5;
    }

    private static Ratio rate(String text) {
        return text.matches("[0-9]{1,18}/[1-9][0-9]{0,17}") ? Ratio.parse(text) : Ratio.ZERO;
    }

    private static Ratio difference(Ratio a, Ratio b) {
        return a.compareTo(b) < 0 ? b.minus(a) : a.minus(b);
    }

    /** A picture's points aren't always square. */
    private static double shape(String ratio) {
        return ratio.matches("[1-9][0-9]{0,8}:[1-9][0-9]{0,8}") ? Ratio.parse(ratio.replace(':', '/')).toDouble() : 1;
    }

    private static int rotation(JsonNode picture) {
        for (var data : picture.path("side_data_list")) {
            if (data.has("rotation")) {
                int degrees = Math.floorMod(data.path("rotation").asInt(0), 360);
                return degrees % 90 == 0 ? degrees : 0;
            }
        }
        return 0;
    }
}
