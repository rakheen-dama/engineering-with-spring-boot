package com.engineeringwithspringboot.showcase.instagram.processing.draft;

import com.engineeringwithspringboot.showcase.instagram.processing.media.PictureFiles;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Reason;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Unusable;
import com.engineeringwithspringboot.showcase.instagram.processing.storage.Bucket;
import com.engineeringwithspringboot.showcase.instagram.processing.storage.Keys;
import com.engineeringwithspringboot.showcase.instagram.processing.storage.WorkFolder.Space;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Gone;
import java.nio.file.Path;
import org.springframework.stereotype.Component;

/** From storage to a task's folder, and back. */
@Component
class Transport {

    private final Bucket bucket;

    Transport(Bucket bucket) {
        this.bucket = bucket;
    }

    /** @param most post-service has looked at the size already; but a sender could send more than was announced */
    Path fetchUpload(String draftId, Space space, long most, Attempt attempt) {
        try {
            return fetch(Keys.upload(draftId), space, "source", most, attempt);
        } catch (Gone e) {
            throw new Unusable(Reason.GAVE_UP);                 // nobody can make it again, unlike a file of our own
        }
    }

    /** One of our own. */
    Path fetch(String key, Space space, String name, Attempt attempt) {
        return fetch(key, space, name, Long.MAX_VALUE, attempt);
    }

    private Path fetch(String key, Space space, String name, long most, Attempt attempt) {
        var file = space.file(name);
        boolean fetched = bucket.download(key, file, most);
        attempt.answered();
        if (!fetched) {
            throw new Unusable(Reason.TOO_DEMANDING);
        }
        return file;
    }

    /** @return the same */
    PictureFiles publish(PictureFiles made, Space space, String draftId) {
        for (var picture : made.pictures()) {
            bucket.upload(space.file(picture.webp()), Keys.media(draftId, picture.webp()));
            bucket.upload(space.file(picture.jpeg()), Keys.media(draftId, picture.jpeg()));
        }
        return made;
    }
}
