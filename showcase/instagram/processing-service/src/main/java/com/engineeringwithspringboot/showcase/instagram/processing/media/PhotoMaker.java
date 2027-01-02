package com.engineeringwithspringboot.showcase.instagram.processing.media;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Makes what is published from an uploaded photo: new files, from its points alone (contracts/media.md, "The published files").
 * ffmpeg gets the picture alone, and is told how to turn it and where its colours come from.
 */
@Component
public class PhotoMaker {

    private static final Logger log = LoggerFactory.getLogger(PhotoMaker.class);

    private static final Duration TIME = Duration.ofSeconds(15);         // the slowest honest photo took 3.6 s
    private static final long LARGEST_FILE = 40 * Limits.MB;
    /** Bytes: what ffmpeg may use (Tools), less what it needs for any photo. */
    private static final long ROOM = 370_000_000;
    /** Bytes for each point while {@link #WHITE_BELOW} is made, on top of the decoded picture. */
    private static final int FLATTENING = 11;
    /**
     * White shows through what is transparent: turned to its negative, the picture fades to black where it is, and back. Before it
     * is made smaller: the colour of what can't be seen, mostly black, would else get into the edges.
     */
    private static final String WHITE_BELOW =
            "format=gbrap,negate=components=r+g+b,premultiply=inplace=1,format=gbrp,negate,";
    private static final String P3_TO_SRGB = "format=gbrp,zscale=pin=smpte432:tin=iec61966-2-1:min=gbr:rin=full"
            + ":p=bt709:t=iec61966-2-1:m=gbr:r=full,";

    private final Tools tools;

    PhotoMaker(Tools tools) {
        this.tools = tools;
    }

    /** Writes the files next to {@code file}. @throws Unusable when it isn't a photo we can read, or not all of one */
    public PictureFiles make(Path file) {
        var photo = Photo.read(file);
        var sizes = photo.sizes();
        var picture = file.resolveSibling("picture");
        photo.write(picture);
        var arguments = new ArrayList<>(Tools.open(photo.format(), Photo.MOST_PIXELS_IN_MEMORY));
        arguments.addAll(List.of("-err_detect", "explode", "-f", photo.format().reader(), "-i", picture.toString()));
        arguments.addAll(PictureFiles.arguments(upright(photo, sizes.getLast()), sizes, file.getParent()));
        try {
            tools.ffmpeg("photo", new Limits(TIME, TIME, LARGEST_FILE), arguments);
        } catch (Tools.Failed e) {
            throw e.as(Reason.DAMAGED);
        }
        return PictureFiles.in(file.getParent(), sizes);
    }

    private static String upright(Photo photo, Size largest) {
        var stored = photo.onItsSide() ? largest.turned() : largest;
        return (photo.transparent() ? fits(photo) + WHITE_BELOW : "") + "scale=" + stored + ":flags=bicubic,"
                + (photo.wide() ? P3_TO_SRGB : "") + turn(photo.orientation());
    }

    /**
     * A very large one is first thinned out to what there is memory for. By leaving points out, not by mixing them: mixing is what
     * {@link #WHITE_BELOW} has to come before.
     */
    private static String fits(Photo photo) {
        long room = (ROOM - photo.pixels() * (photo.deep() ? 8 : 4)) / FLATTENING;
        if (photo.pixels() <= room || room <= 0) {
            return "";                                       // or there isn't even enough for decoding it, and ffmpeg will say so
        }
        double share = Math.sqrt((double) room / photo.pixels());
        log.info("a transparent photo of {} million points is thinned out first", photo.pixels() / 1_000_000);
        return "scale=" + new Size(Math.max(1, (int) (photo.width() * share)), Math.max(1, (int) (photo.height() * share)))
                + ":flags=neighbor,";
    }

    /** What undoes each of EXIF's eight orientations. */
    private static String turn(int orientation) {
        return switch (orientation) {
            case 2 -> "hflip";
            case 3 -> "hflip,vflip";
            case 4 -> "vflip";
            case 5 -> "transpose=cclock_flip";
            case 6 -> "transpose=clock";
            case 7 -> "transpose=clock_flip";
            case 8 -> "transpose=cclock";
            default -> "null";
        };
    }
}
