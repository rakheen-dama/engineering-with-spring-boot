package com.engineeringwithspringboot.showcase.instagram.processing.draft;

import com.engineeringwithspringboot.showcase.instagram.processing.media.PictureFiles.Picture;
import java.util.List;

/**
 * What is published of a draft, as post-service keeps it: {@code media} in contracts/schemas/ready.schema.json.
 *
 * @param width of the largest picture, or of a video's largest quality
 * @param video null for a photo
 */
public record Media(int width, int height, String preview, List<Picture> pictures, Video video) {

    public record Video(String playlist, double seconds, boolean sound, List<VideoQuality> qualities) {
    }

    public record VideoQuality(String name, int width, int height, long bitsPerSecond) {
    }
}
