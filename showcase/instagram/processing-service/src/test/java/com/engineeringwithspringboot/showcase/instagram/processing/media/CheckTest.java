package com.engineeringwithspringboot.showcase.instagram.processing.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** What ffprobe said, judged. */
class CheckTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SOUND = "{'index':1,'codec_type':'audio','codec_name':'aac'}";

    private static Source judge(String duration, String... streams) {
        var file = "{'streams':[" + String.join(",", streams) + "],'format':{'duration':'" + duration + "'}}";
        return Check.judge(Format.MP4, JSON.readTree(file.replace('\'', '"')), Duration.ofMinutes(10));
    }

    private static String picture(int width, int height, String average, String real, String more) {
        return "{'index':0,'codec_type':'video','codec_name':'h264','width':" + width + ",'height':" + height
                + ",'avg_frame_rate':'" + average + "','r_frame_rate':'" + real + "','disposition':{'attached_pic':0}" + more + "}";
    }

    private static String picture(int width, int height) {
        return picture(width, height, "25/1", "25/1", "");
    }

    private static void refused(Reason reason, String duration, String... streams) {
        assertThatThrownBy(() -> judge(duration, streams))
                .isInstanceOfSatisfying(Unusable.class, e -> assertThat(e.reason()).isEqualTo(reason));
    }

    @Test
    void refusesWhatWontBecomeAClip() {
        refused(Reason.NO_PICTURE, "10", SOUND);
        refused(Reason.NO_PICTURE, "10", SOUND, picture(600, 600).replace("'attached_pic':0", "'attached_pic':1"));
        refused(Reason.PICTURE_TOO_LARGE, "10", picture(4000, 3000));
        refused(Reason.PICTURE_TOO_LARGE, "10", picture(1920, 1088));
        refused(Reason.TOO_LONG, "660", picture(1280, 720));
        refused(Reason.TOO_LONG, "600.6", picture(1280, 720));
        refused(Reason.NOT_A_VIDEO, "10", picture(0, 0));
        assertThat(judge("600.4", picture(1920, 1080), SOUND).qualities()).hasSize(3);
        assertThat(judge("10", picture(1080, 1920)).sound()).as("no sound").isNull();
        assertThat(judge("N/A", picture(1280, 720))).as("a browser's recording doesn't say").isNotNull();
    }

    @Test
    void publishesAtMostThirtyPicturesASecond() {
        assertThat(rate("60/1", "60/1")).hasToString("30");
        assertThat(rate("50/1", "50/1")).hasToString("25");
        assertThat(rate("60000/1001", "60000/1001")).hasToString("30000/1001");
        assertThat(rate("24000/1001", "24000/1001")).hasToString("24000/1001");
        assertThat(rate("12/1", "12/1")).hasToString("12");
        assertThat(rate("2997/125", "24000/1001")).as("as good as the same").hasToString("24000/1001");
        assertThat(rate("2571/100", "30/1")).as("varies").hasToString("30");
        assertThat(rate("0/0", "90000/1")).as("doesn't say").hasToString("30");
        assertThat(rate("1/10", "1/10")).as("too slow to have a keyframe every 2 s").hasToString("30");
        assertThat(judge("10", picture(1280, 720, "0/0", "90000/1", "")).frameTime()).hasToString("1/30");
    }

    private static Ratio rate(String average, String real) {
        return judge("10", picture(1280, 720, average, real, "")).rate();
    }

    @Test
    void neverLargerThanTheSourceAndUprightStaysUpright() {
        assertThat(sizes(picture(1920, 1080))).isEqualTo("720p 1280x720, 480p 854x480, 240p 426x240");
        assertThat(sizes(picture(640, 360))).isEqualTo("480p 640x360, 240p 426x240");
        assertThat(sizes(picture(200, 100))).isEqualTo("240p 200x100");
        assertThat(sizes(picture(720, 1280))).isEqualTo("720p 720x1280, 480p 480x854, 240p 240x426");
        var phone = picture(1280, 720, "25/1", "25/1", ",'side_data_list':[{'rotation':-90}]");
        assertThat(sizes(phone)).isEqualTo("720p 720x1280, 480p 480x854, 240p 240x426");
        assertThat(judge("10", phone).rotation()).isEqualTo(270);
        assertThat(sizes(picture(720, 576, "25/1", "25/1", ",'sample_aspect_ratio':'64:45'")))
                .as("points that aren't square").startsWith("720p 1024x576");
    }

    private static String sizes(String stream) {
        return String.join(", ", judge("10", stream).qualities().stream()
                .map(q -> q.name() + " " + q.width() + "x" + q.height()).toList());
    }

    /** What its stills are made by: as it is shown, points that aren't square made so. */
    @Test
    void itsPictureUpright() {
        assertThat(shown(picture(1920, 1080))).isEqualTo("1920x1080");
        assertThat(shown(picture(1280, 720, "25/1", "25/1", ",'side_data_list':[{'rotation':-90}]"))).isEqualTo("720x1280");
        assertThat(shown(picture(720, 576, "25/1", "25/1", ",'sample_aspect_ratio':'64:45'"))).isEqualTo("1024x576");
        assertThat(shown(picture(720, 576, "25/1", "25/1", ",'sample_aspect_ratio':'999999999:1'"))).isEqualTo("16000x576");
    }

    private static String shown(String stream) {
        var source = judge("10", stream);
        return source.width() + "x" + source.height();
    }

    /** contracts/media.md: the reasons with their texts, in the order of the table. */
    @Test
    void everyReasonAndItsText() throws java.io.IOException {
        var rows = java.nio.file.Files.readString(java.nio.file.Path.of("../contracts/media.md")).lines()
                .dropWhile(l -> !l.startsWith("| Reason | For | Text |")).skip(2).takeWhile(l -> l.startsWith("|"))
                .map(l -> l.split("\\s*\\|\\s*")).toList();
        assertThat(rows.stream().map(r -> r[1].replace("`", "")).distinct()).containsExactlyInAnyOrderElementsOf(
                java.util.Arrays.stream(Reason.values()).map(Reason::key).toList());
        assertThat(rows).allSatisfy(r -> assertThat(Reason.of(r[1].replace("`", "")).text(!r[2].equals("video"), Duration.ofSeconds(90)))
                .isEqualTo(r[3]));
    }

    @Test
    void saysItInWordsFromAList() {
        assertThat(Reason.TOO_LONG.text(false, Duration.ofMinutes(10))).isEqualTo("This video is longer than 10 minutes.");
        assertThat(Reason.TOO_LONG.text(false, Duration.ofSeconds(90))).isEqualTo("This video is longer than 90 seconds.");
        assertThat(Reason.PICTURE_TOO_LARGE.text(false, Duration.ZERO)).isEqualTo("This video is larger than 1920 × 1080.");
        assertThat(Reason.PICTURE_TOO_LARGE.text(true, Duration.ZERO))
                .isEqualTo("This photo is too large: 50 megapixels and 16,000 pixels on a side at most.");
        assertThat(Reason.of("not-a-video")).isEqualTo(Reason.NOT_A_VIDEO);
    }
}
