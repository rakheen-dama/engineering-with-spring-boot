package com.engineeringwithspringboot.youtube.systemtests.ep05;

/**
 * Presigned parts: the client reports each part's ETag, video-service checks it against storage (ListParts) and
 * records it; a resuming client asks which parts are missing and sends only those.
 */
class MultipartTest extends ResumableUploadContract {

    @Override
    protected String mode() {
        return "multipart";
    }
}
