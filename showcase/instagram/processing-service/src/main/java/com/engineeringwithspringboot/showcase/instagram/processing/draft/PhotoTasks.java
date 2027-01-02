package com.engineeringwithspringboot.showcase.instagram.processing.draft;

import com.engineeringwithspringboot.showcase.instagram.processing.media.PictureFiles;
import io.temporal.activity.ActivityInterface;

@ActivityInterface
public interface PhotoTasks {

    /** All there is to do for a photo: fetch it, look at it, make every file and the preview, and store them. */
    PictureFiles photo(String draftId);
}
