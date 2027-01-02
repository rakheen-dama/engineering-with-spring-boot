package com.engineeringwithspringboot.showcase.instagram.processing.draft;

import com.engineeringwithspringboot.showcase.instagram.processing.ProcessingProperties;
import com.engineeringwithspringboot.showcase.instagram.processing.media.PhotoMaker;
import com.engineeringwithspringboot.showcase.instagram.processing.media.PictureFiles;
import com.engineeringwithspringboot.showcase.instagram.processing.storage.WorkFolder;
import org.springframework.stereotype.Component;

@Component
public class PhotoWork implements PhotoTasks {

    private final Transport transport;
    private final WorkFolder folder;
    private final PhotoMaker maker;
    private final long most;

    PhotoWork(Transport transport, WorkFolder folder, PhotoMaker maker, ProcessingProperties properties) {
        this.transport = transport;
        this.folder = folder;
        this.maker = maker;
        this.most = properties.limits().photo().toBytes();
    }

    @Override
    public PictureFiles photo(String draftId) {
        return Attempt.of("photo", attempt -> {
            try (var space = folder.open(attempt::noRoom)) {
                return transport.publish(maker.make(transport.fetchUpload(draftId, space, most, attempt)), space, draftId);
            }
        });
    }
}
